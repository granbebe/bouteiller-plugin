package io.jenkins.plugins.bouteiller.dependencytrack;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.model.Job;
import hudson.model.Run;
import hudson.model.TaskListener;
import hudson.model.listeners.RunListener;
import io.jenkins.plugins.bouteiller.BouteillerConfiguration;
import io.jenkins.plugins.bouteiller.DependencyTrackPlugin;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Finds the upload of the Jenkins Dependency-Track plugin when a build of any kind completes: the action of the
 * synchronous mode, and the end of the log for the address of the API and the asynchronous mode.
 */
@Extension
public final class DependencyTrackRunListener extends RunListener<Run<?, ?>> {
    private static final Logger LOGGER = Logger.getLogger(DependencyTrackRunListener.class.getName());
    /**
     * Bytes read at the end of the log: the plugin prints its lines when its step runs, near the end of a build. A log
     * of half a million lines (seen on a real controller) is not read in full.
     */
    static final int LOG_TAIL = 512 * 1024;

    @Override
    public void onCompleted(Run<?, ?> run, @NonNull TaskListener listener) {
        if (!BouteillerConfiguration.get().isDependencyTrackEnabled() || !DependencyTrackPlugin.isInstalled()) {
            return;
        }
        try {
            DependencyTrackUpload upload = find(run);
            if (upload != null && upload.identifiesProject()) {
                DependencyTrackIndex.get().update(target(run), upload);
            }
        } catch (IOException | RuntimeException | LinkageError e) {
            // Finding uploads must never fail a build.
            LOGGER.log(Level.WARNING, "Cannot read the Dependency-Track upload of " + run, e);
        }
    }

    /**
     * The build an upload is recorded on: the build of the enclosing job, which has the same number, for a part of it
     * (module of a Maven project, configuration of a multi-configuration project), as for the SonarQube analyses: the
     * app shows the jobs users see.
     */
    static Run<?, ?> target(Run<?, ?> run) {
        if (run.getParent().getParent() instanceof Job<?, ?> enclosing) {
            Run<?, ?> build = enclosing.getBuildByNumber(run.getNumber());
            if (build != null) {
                return build;
            }
        }
        return run;
    }

    /** The upload of a build: the project of its action when there is one, the address of the API from its log. */
    @CheckForNull
    static DependencyTrackUpload find(Run<?, ?> run) throws IOException {
        DependencyTrackUpload fromLog = scanLog(run);
        DependencyTrackUpload fromAction = DependencyTrackActions.upload(run);
        if (fromAction == null) {
            return fromLog;
        }
        String apiUrl = fromLog == null ? null : fromLog.getApiUrl();
        return new DependencyTrackUpload(apiUrl, fromAction.getFrontendUrl(), fromAction.getProjectId(), fromAction.getProjectName(),
                fromAction.getProjectVersion(), true);
    }

    @CheckForNull
    static DependencyTrackUpload scanLog(Run<?, ?> run) throws IOException {
        var text = run.getLogText();
        long length = text.length();
        long start = Math.max(0, length - LOG_TAIL);
        ByteArrayOutputStream tail = new ByteArrayOutputStream();
        // The offset reached: nothing read, nothing uploaded.
        if (text.writeRawLogTo(start, tail) <= start) {
            return null;
        }
        String[] lines = tail.toString(run.getCharset()).split("\n", -1);
        DependencyTrackLogScanner scanner = new DependencyTrackLogScanner();
        // A tail starting in the middle of a line skips that line.
        for (int index = start > 0 ? 1 : 0; index < lines.length; index++) {
            scanner.line(lines[index]);
        }
        return scanner.upload();
    }
}
