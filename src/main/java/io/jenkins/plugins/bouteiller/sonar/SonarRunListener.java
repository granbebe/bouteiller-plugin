package io.jenkins.plugins.bouteiller.sonar;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.ExtensionList;
import hudson.model.Run;
import hudson.model.TaskListener;
import hudson.model.listeners.RunListener;
import hudson.security.ACL;
import hudson.util.DaemonThreadFactory;
import hudson.util.NamingThreadFactory;
import io.jenkins.plugins.bouteiller.BouteillerConfiguration;
import io.jenkins.plugins.bouteiller.Pipelines;
import io.jenkins.plugins.bouteiller.pipeline.PipelineRuns;
import io.jenkins.plugins.bouteiller.pipeline.PipelineSonarLogs;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Finds the SonarQube analyses of a Pipeline build when it completes ({@link PipelineSonarLogs}).
 *
 * <p>The logs of the steps are read off the thread that completes the build, which would otherwise wait for megabytes
 * of logs of a large Pipeline before the build ends: the analyses appear on the build (API, index of the last
 * analyses) a moment after it completed, instead of right at its end. Push events never carry them, so none misses
 * them. One thread: builds that complete together are read one after the other, bounding the load on the controller.
 */
@Extension
public final class SonarRunListener extends RunListener<Run<?, ?>> {
    private static final Logger LOGGER = Logger.getLogger(SonarRunListener.class.getName());

    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            new NamingThreadFactory(new DaemonThreadFactory(), "Bouteiller SonarQube logs"));

    @Override
    public void onCompleted(Run<?, ?> run, @NonNull TaskListener listener) {
        if (!Pipelines.isInstalled() || !PipelineRuns.isPipeline(run) || !BouteillerConfiguration.get().isSonarEnabled()) {
            return;
        }
        executor.execute(() -> scan(run));
    }

    private static void scan(Run<?, ?> run) {
        // Finding analyses must never fail; an exception of an executor task would otherwise be lost.
        try (var ignored = ACL.as2(ACL.SYSTEM2)) {
            if (!run.getRootDir().isDirectory()) {
                // Deleted meanwhile: saving it would create its directory again.
                return;
            }
            SonarAnalysesAction.recordCompleted(run, PipelineSonarLogs.analyses(run));
        } catch (IOException | RuntimeException e) {
            LOGGER.log(Level.WARNING, "Cannot read the SonarQube analyses of " + run, e);
        }
    }

    /** Waits until the builds completed so far were read; for tests. */
    static void awaitScans() throws InterruptedException, ExecutionException, TimeoutException {
        ExtensionList.lookupSingleton(SonarRunListener.class).executor.submit(() -> {}).get(30, TimeUnit.SECONDS);
    }
}
