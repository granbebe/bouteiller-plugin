package io.jenkins.plugins.bouteiller.sonar;

import hudson.model.InvisibleAction;
import hudson.model.Job;
import hudson.model.Run;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/** The SonarQube analyses of a build, kept with the build. */
public final class SonarAnalysesAction extends InvisibleAction {
    private static final Logger LOGGER = Logger.getLogger(SonarAnalysesAction.class.getName());

    private final List<SonarAnalysis> analyses = new ArrayList<>();

    public synchronized List<SonarAnalysis> getAnalyses() {
        return List.copyOf(analyses);
    }

    /**
     * Adds the analyses not seen yet; one with its task replaces the same one seen without. Whether anything
     * changed.
     */
    synchronized boolean addAll(List<SonarAnalysis> found) {
        boolean changed = false;
        for (SonarAnalysis analysis : found) {
            int same = -1;
            for (int index = 0; index < analyses.size() && same < 0; index++) {
                if (analysis.isSameAs(analyses.get(index))) {
                    same = index;
                }
            }
            if (same < 0) {
                analyses.add(analysis);
                changed = true;
            } else if (analyses.get(same).getCeTaskId() == null && analysis.getCeTaskId() != null) {
                analyses.set(same, analysis);
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Records analyses on a build, or on the build of the enclosing job for a part of it (module of a Maven project,
     * configuration of a multi-configuration project), which has the same number: the app shows the jobs users see.
     * The log of a Maven project repeats the lines of its modules: the same task is recorded once.
     */
    static void record(Run<?, ?> run, List<SonarAnalysis> found) {
        record(run, found, false);
    }

    /**
     * Same as {@link #record(Run, List)} for analyses found after the build completed, off its thread: the build is
     * saved whatever its state, since a Pipeline build saves itself for the last time before it stops building.
     */
    static void recordCompleted(Run<?, ?> run, List<SonarAnalysis> found) {
        record(run, found, true);
    }

    private static void record(Run<?, ?> run, List<SonarAnalysis> found, boolean completed) {
        if (found.isEmpty()) {
            return;
        }
        Run<?, ?> target = run;
        if (run.getParent().getParent() instanceof Job<?, ?> enclosing) {
            Run<?, ?> build = enclosing.getBuildByNumber(run.getNumber());
            if (build != null) {
                target = build;
            }
        }
        SonarAnalysesAction action;
        synchronized (target) {
            action = target.getAction(SonarAnalysesAction.class);
            if (action == null) {
                action = new SonarAnalysesAction();
                target.addAction(action);
            }
        }
        if (!action.addAll(found)) {
            return;
        }
        // Checked again here: the build may have been discarded while its logs were read, and saving it would then
        // create its directory again, and index a build that no longer exists.
        if (!target.getRootDir().isDirectory()) {
            return;
        }
        SonarIndex.get().update(target, action.getAnalyses());
        // A build in progress is saved at its end; one already saved (analyses found as its log closes, or after it
        // completed) is saved again.
        if (completed || !target.isBuilding()) {
            try {
                target.save();
            } catch (IOException e) {
                LOGGER.log(Level.WARNING, "Cannot save the SonarQube analyses of " + target, e);
            }
        }
    }
}
