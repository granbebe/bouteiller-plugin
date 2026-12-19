package io.jenkins.plugins.bouteiller.sonar;

import hudson.BulkChange;
import hudson.Extension;
import hudson.XmlFile;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.Run;
import hudson.model.Saveable;
import hudson.model.listeners.ItemListener;
import hudson.model.listeners.SaveableListener;
import io.jenkins.plugins.bouteiller.util.StoreFiles;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;

/**
 * The last analysis of each SonarQube project of each job, in
 * {@code JENKINS_HOME/io.jenkins.plugins.bouteiller.sonar.SonarIndex.xml}: one request gives the app every link of the
 * controller, and the links outlive the rotation of the builds. Follows the renaming and the deletion of jobs.
 */
@Extension
public final class SonarIndex implements Saveable {
    private static final Logger LOGGER = Logger.getLogger(SonarIndex.class.getName());
    /** Projects kept per job: a job analyzing more is unusual (one per module of a repository). */
    static final int MAX_PER_JOB = 20;

    /** Job full name → its analyses, one per project, branch and pull request. */
    private final Map<String, List<Entry>> jobs = new HashMap<>();
    private transient boolean loaded;
    /** The file could neither be read nor moved aside: saving would overwrite what it holds. */
    private transient boolean unwritable;

    /** The last analysis of a project by a job. */
    public static final class Entry {
        private final SonarAnalysis analysis;
        private final int build;
        private final long analyzedAt;

        Entry(SonarAnalysis analysis, int build, long analyzedAt) {
            this.analysis = analysis;
            this.build = build;
            this.analyzedAt = analyzedAt;
        }

        public SonarAnalysis getAnalysis() {
            return analysis;
        }

        public int getBuild() {
            return build;
        }

        /** Milliseconds since 1970, when the analysis was found in the log. */
        public long getAnalyzedAt() {
            return analyzedAt;
        }

        boolean isSameProject(SonarAnalysis other) {
            return analysis.getServerUrl().equals(other.getServerUrl())
                    && analysis.getProjectKey().equals(other.getProjectKey())
                    && Objects.equals(analysis.getBranch(), other.getBranch())
                    && Objects.equals(analysis.getPullRequest(), other.getPullRequest());
        }

        public Map<String, Object> toJson() {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("serverUrl", analysis.getServerUrl());
            json.put("projectKey", analysis.getProjectKey());
            json.put("branch", analysis.getBranch());
            json.put("pullRequest", analysis.getPullRequest());
            json.put("ceTaskId", analysis.getCeTaskId());
            json.put("build", (long) build);
            json.put("analyzedAt", analyzedAt);
            return json;
        }
    }

    public static SonarIndex get() {
        return Jenkins.get().getExtensionList(SonarIndex.class).getInstance(SonarIndex.class);
    }

    private XmlFile file() {
        return new XmlFile(Jenkins.XSTREAM2, new File(Jenkins.get().getRootDir(), getClass().getName() + ".xml"));
    }

    private synchronized void ensureLoaded() {
        if (loaded) {
            return;
        }
        loaded = true;
        // An unreadable file is moved aside rather than overwritten by the next save (cf. StoreFiles).
        unwritable = !StoreFiles.load(file(), this, jobs::clear, LOGGER, "the SonarQube analyses");
    }

    @Override
    public synchronized void save() throws IOException {
        if (BulkChange.contains(this)) {
            return;
        }
        XmlFile file = file();
        if (unwritable) {
            throw new IOException("Not saved: " + file + " could not be read, nor moved aside");
        }
        file.write(this);
        SaveableListener.fireOnChange(this, file);
    }

    private void saveQuietly() {
        try {
            save();
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "Cannot save the SonarQube analyses", e);
        }
    }

    /** Records the analyses of a build; a later build of the same job replaces the entry of the same project. */
    synchronized void update(Run<?, ?> run, List<SonarAnalysis> analyses) {
        ensureLoaded();
        String job = run.getParent().getFullName();
        List<Entry> entries = new ArrayList<>(jobs.getOrDefault(job, List.of()));
        long now = System.currentTimeMillis();
        boolean changed = false;
        for (SonarAnalysis analysis : analyses) {
            int same = -1;
            for (int index = 0; index < entries.size() && same < 0; index++) {
                if (entries.get(index).isSameProject(analysis)) {
                    same = index;
                }
            }
            if (same >= 0) {
                Entry previous = entries.get(same);
                // An older build completing after a newer one keeps the newer entry.
                if (previous.build > run.getNumber()
                        || (previous.build == run.getNumber() && previous.analysis.equals(analysis))) {
                    continue;
                }
                entries.set(same, new Entry(analysis, run.getNumber(), now));
            } else {
                entries.add(new Entry(analysis, run.getNumber(), now));
            }
            changed = true;
        }
        if (!changed) {
            return;
        }
        while (entries.size() > MAX_PER_JOB) {
            entries.remove(entries.stream()
                    .min((left, right) -> Long.compare(left.analyzedAt, right.analyzedAt))
                    .orElseThrow());
        }
        jobs.put(job, List.copyOf(entries));
        saveQuietly();
    }

    /** The analyses of every job, by job full name. */
    public synchronized Map<String, List<Entry>> all() {
        ensureLoaded();
        return Map.copyOf(jobs);
    }

    /** A job or folder renamed or moved: its jobs follow. */
    synchronized void moved(String oldFullName, String newFullName) {
        ensureLoaded();
        Map<String, List<Entry>> renamed = new HashMap<>();
        jobs.entrySet().removeIf(entry -> {
            String name = entry.getKey();
            if (name.equals(oldFullName)) {
                renamed.put(newFullName, entry.getValue());
                return true;
            }
            if (name.startsWith(oldFullName + "/")) {
                renamed.put(newFullName + name.substring(oldFullName.length()), entry.getValue());
                return true;
            }
            return false;
        });
        if (!renamed.isEmpty()) {
            jobs.putAll(renamed);
            saveQuietly();
        }
    }

    /** A job or folder deleted: its jobs leave the index. */
    synchronized void deleted(String fullName) {
        ensureLoaded();
        if (jobs.keySet().removeIf(name -> name.equals(fullName) || name.startsWith(fullName + "/"))) {
            saveQuietly();
        }
    }

    /** Keeps the index in step with the jobs. */
    @Extension
    public static final class Listener extends ItemListener {
        @Override
        public void onLocationChanged(Item item, String oldFullName, String newFullName) {
            get().moved(oldFullName, newFullName);
        }

        @Override
        public void onDeleted(Item item) {
            if (item instanceof Job<?, ?> || item instanceof hudson.model.ItemGroup<?>) {
                get().deleted(item.getFullName());
            }
        }
    }
}
