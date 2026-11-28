package io.jenkins.plugins.bouteiller.sonar;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.model.Run;
import hudson.model.TaskListener;
import hudson.model.listeners.RunListener;
import io.jenkins.plugins.bouteiller.BouteillerConfiguration;
import io.jenkins.plugins.bouteiller.Pipelines;
import io.jenkins.plugins.bouteiller.pipeline.PipelineRuns;
import io.jenkins.plugins.bouteiller.pipeline.PipelineSonarLogs;
import java.io.IOException;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Finds the SonarQube analyses of a Pipeline build when it completes ({@link PipelineSonarLogs}). */
@Extension
public final class SonarRunListener extends RunListener<Run<?, ?>> {
    private static final Logger LOGGER = Logger.getLogger(SonarRunListener.class.getName());

    @Override
    public void onCompleted(Run<?, ?> run, @NonNull TaskListener listener) {
        if (!Pipelines.isInstalled() || !PipelineRuns.isPipeline(run) || !BouteillerConfiguration.get().isSonarEnabled()) {
            return;
        }
        try {
            SonarAnalysesAction.record(run, PipelineSonarLogs.analyses(run));
        } catch (IOException | RuntimeException e) {
            // Finding analyses must never fail a build.
            LOGGER.log(Level.WARNING, "Cannot read the SonarQube analyses of " + run, e);
        }
    }
}
