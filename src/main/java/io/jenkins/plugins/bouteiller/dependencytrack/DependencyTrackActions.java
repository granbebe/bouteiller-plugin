package io.jenkins.plugins.bouteiller.dependencytrack;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import hudson.model.Run;
import org.jenkinsci.plugins.DependencyTrack.ResultLinkAction;

/**
 * Reads the action the Jenkins Dependency-Track plugin adds to a build in synchronous mode. Refers to that plugin:
 * call only when {@link io.jenkins.plugins.bouteiller.DependencyTrackPlugin#isInstalled()}.
 *
 * <p>Its actions are not exported in the API of the build ({@code /api/json} shows them as {@code {}}): this
 * is why the app reads them through this plugin.
 */
final class DependencyTrackActions {
    private DependencyTrackActions() {}

    /** The project of the synchronous upload of a build, or {@code null} without the action. */
    @CheckForNull
    static DependencyTrackUpload upload(Run<?, ?> run) {
        ResultLinkAction action = run.getAction(ResultLinkAction.class);
        if (action == null || action.getProjectId() == null || action.getProjectId().isBlank()) {
            return null;
        }
        return new DependencyTrackUpload(null, action.getDependencyTrackUrl(), action.getProjectId(), action.getProjectName(),
                action.getProjectVersion(), true);
    }
}
