package io.jenkins.plugins.bouteiller.dependencytrack;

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
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;

/**
 * The last upload of each Dependency-Track project of each job, in
 * {@code JENKINS_HOME/io.jenkins.plugins.bouteiller.dependencytrack.DependencyTrackIndex.xml}: one request gives the
 * app every link of the controller, and the links outlive the rotation of the builds. Follows the renaming and the
 * deletion of jobs, as the index of the SonarQube analyses.
 */
@Extension
public final class DependencyTrackIndex implements Saveable {
    private static final Logger LOGGER = Logger.getLogger(DependencyTrackIndex.class.getName());
    /** Projects kept per job: a job uploading more is unusual (one BOM per module). */
    static final int MAX_PER_JOB = 20;

    /** Job full name → its uploads, one per project. */
    private final Map<String, List<Entry>> jobs = new HashMap<>();
    private transient boolean loaded;
    /** The file could neither be read nor moved aside: saving would overwrite what it holds. */
    private transient boolean unwritable;

    /** The last upload of a project by a job. */
    public static final class Entry {
        private final DependencyTrackUpload upload;
        private final int build;
        private final long uploadedAt;

        Entry(DependencyTrackUpload upload, int build, long uploadedAt) {
            this.upload = upload;
            this.build = build;
            this.uploadedAt = uploadedAt;
        }

        public DependencyTrackUpload getUpload() {
            return upload;
        }

        public int getBuild() {
            return build;
        }

        /** Milliseconds since 1970, when the build completed. */
        public long getUploadedAt() {
            return uploadedAt;
        }

        public Map<String, Object> toJson() {
            Map<String, Object> json = new LinkedHashMap<>(upload.toJson());
            json.put("build", (long) build);
            json.put("uploadedAt", uploadedAt);
            return json;
        }
    }

    public static DependencyTrackIndex get() {
        return Jenkins.get().getExtensionList(DependencyTrackIndex.class).getInstance(DependencyTrackIndex.class);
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
        unwritable = !StoreFiles.load(file(), this, jobs::clear, LOGGER, "the Dependency-Track uploads");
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

    /** Records the upload of a build; a later build of the same job replaces the entry of the same project. */
    synchronized void update(Run<?, ?> run, DependencyTrackUpload upload) {
        ensureLoaded();
        String job = run.getParent().getFullName();
        List<Entry> entries = new ArrayList<>(jobs.getOrDefault(job, List.of()));
        int same = -1;
        for (int index = 0; index < entries.size() && same < 0; index++) {
            if (entries.get(index).upload.isSameProject(upload)) {
                same = index;
            }
        }
        Entry entry = new Entry(upload, run.getNumber(), System.currentTimeMillis());
        if (same >= 0) {
            Entry previous = entries.get(same);
            // An older build completing after a newer one keeps the newer entry.
            if (previous.build > run.getNumber() || (previous.build == run.getNumber() && previous.upload.equals(upload))) {
                return;
            }
            entries.set(same, entry);
        } else {
            entries.add(entry);
        }
        while (entries.size() > MAX_PER_JOB) {
            entries.remove(entries.stream()
                    .min((left, right) -> Long.compare(left.uploadedAt, right.uploadedAt))
                    .orElseThrow());
        }
        jobs.put(job, List.copyOf(entries));
        try {
            save();
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "Cannot save the Dependency-Track uploads", e);
        }
    }

    /** The uploads of every job, by job full name. */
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
            try {
                save();
            } catch (IOException e) {
                LOGGER.log(Level.WARNING, "Cannot save the Dependency-Track uploads", e);
            }
        }
    }

    /** A job or folder deleted: its jobs leave the index. */
    synchronized void deleted(String fullName) {
        ensureLoaded();
        if (jobs.keySet().removeIf(name -> name.equals(fullName) || name.startsWith(fullName + "/"))) {
            try {
                save();
            } catch (IOException e) {
                LOGGER.log(Level.WARNING, "Cannot save the Dependency-Track uploads", e);
            }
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
