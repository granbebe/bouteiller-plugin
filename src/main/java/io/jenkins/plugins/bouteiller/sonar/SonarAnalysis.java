package io.jenkins.plugins.bouteiller.sonar;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import java.io.Serializable;
import java.util.Objects;

/**
 * A SonarQube analysis made by a build, as the scanner reported it at the end of the analysis: the server, the project
 * and, when the scanner printed it, the task that processes the report on the server. The plugin never calls
 * SonarQube: the app looks the analysis up with its own token.
 */
public final class SonarAnalysis implements Serializable {
    private static final long serialVersionUID = 1L;

    private final String serverUrl;
    // The key of the SonarQube project (e.g. com.example:app), printed in the build log: not a secret.
    @SuppressWarnings("lgtm[jenkins/plaintext-storage]")
    private final String projectKey;
    private final String branch;
    private final String pullRequest;
    private final String ceTaskId;

    public SonarAnalysis(
            @NonNull String serverUrl,
            @NonNull String projectKey,
            @CheckForNull String branch,
            @CheckForNull String pullRequest,
            @CheckForNull String ceTaskId) {
        this.serverUrl = serverUrl;
        this.projectKey = projectKey;
        this.branch = branch;
        this.pullRequest = pullRequest;
        this.ceTaskId = ceTaskId;
    }

    /** Address of the server as the scanner printed it, without a trailing slash. */
    @NonNull
    public String getServerUrl() {
        return serverUrl;
    }

    @NonNull
    public String getProjectKey() {
        return projectKey;
    }

    /** Branch of the analysis when the dashboard address names one (editions with branch analysis). */
    @CheckForNull
    public String getBranch() {
        return branch;
    }

    /** Key of the pull request of the analysis when the dashboard address names one. */
    @CheckForNull
    public String getPullRequest() {
        return pullRequest;
    }

    /** Identifier of the task processing the report ({@code api/ce/task?id=}). */
    @CheckForNull
    public String getCeTaskId() {
        return ceTaskId;
    }

    /** In the JSON of the API. */
    public java.util.Map<String, Object> toJson() {
        java.util.Map<String, Object> json = new java.util.LinkedHashMap<>();
        json.put("serverUrl", serverUrl);
        json.put("projectKey", projectKey);
        json.put("branch", branch);
        json.put("pullRequest", pullRequest);
        json.put("ceTaskId", ceTaskId);
        return json;
    }

    /** The same analysis seen twice: the same task, or the same project without a task. */
    boolean isSameAs(SonarAnalysis other) {
        if (ceTaskId != null && other.ceTaskId != null) {
            return ceTaskId.equals(other.ceTaskId);
        }
        return serverUrl.equals(other.serverUrl)
                && projectKey.equals(other.projectKey)
                && Objects.equals(branch, other.branch)
                && Objects.equals(pullRequest, other.pullRequest);
    }

    @Override
    public boolean equals(Object object) {
        return object instanceof SonarAnalysis other
                && serverUrl.equals(other.serverUrl)
                && projectKey.equals(other.projectKey)
                && Objects.equals(branch, other.branch)
                && Objects.equals(pullRequest, other.pullRequest)
                && Objects.equals(ceTaskId, other.ceTaskId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(serverUrl, projectKey, branch, pullRequest, ceTaskId);
    }

    @Override
    public String toString() {
        return serverUrl + " " + projectKey + (branch == null ? "" : " branch " + branch)
                + (pullRequest == null ? "" : " pull request " + pullRequest)
                + (ceTaskId == null ? "" : " task " + ceTaskId);
    }
}
