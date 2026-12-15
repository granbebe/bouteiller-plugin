package io.jenkins.plugins.bouteiller.dependencytrack;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * An upload of a BOM to Dependency-Track by the Jenkins Dependency-Track plugin, as far as a build tells it:
 * in synchronous mode, its action gives the project (UUID, name and version); in asynchronous mode, only its log does,
 * and then only the UUID when the job designates the project by UUID.
 */
public final class DependencyTrackUpload {
    @CheckForNull
    private final String apiUrl;
    @CheckForNull
    private final String frontendUrl;
    @CheckForNull
    private final String projectId;
    @CheckForNull
    private final String projectName;
    @CheckForNull
    private final String projectVersion;
    private final boolean synchronous;

    public DependencyTrackUpload(@CheckForNull String apiUrl, @CheckForNull String frontendUrl, @CheckForNull String projectId,
            @CheckForNull String projectName, @CheckForNull String projectVersion, boolean synchronous) {
        this.apiUrl = blankToNull(apiUrl);
        this.frontendUrl = blankToNull(frontendUrl);
        this.projectId = blankToNull(projectId);
        this.projectName = blankToNull(projectName);
        this.projectVersion = blankToNull(projectVersion);
        this.synchronous = synchronous;
    }

    @CheckForNull
    private static String blankToNull(@CheckForNull String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    /** Address of the API server, from the log ({@code Publishing artifact … to Dependency-Track - <url>}). */
    @CheckForNull
    public String getApiUrl() {
        return apiUrl;
    }

    /** Address of the web interface the plugin links to (its Frontend URL, the API address by default). */
    @CheckForNull
    public String getFrontendUrl() {
        return frontendUrl;
    }

    @CheckForNull
    public String getProjectId() {
        return projectId;
    }

    @CheckForNull
    public String getProjectName() {
        return projectName;
    }

    @CheckForNull
    public String getProjectVersion() {
        return projectVersion;
    }

    public boolean isSynchronous() {
        return synchronous;
    }

    /** Whether the upload tells which project it went to: an UUID, or a name. */
    public boolean identifiesProject() {
        return projectId != null || projectName != null;
    }

    /** Same server and same project: a later upload of the job replaces the entry. */
    boolean isSameProject(DependencyTrackUpload other) {
        if (projectId != null && other.projectId != null) {
            return projectId.equals(other.projectId);
        }
        return Objects.equals(apiUrl, other.apiUrl) && Objects.equals(projectName, other.projectName)
                && Objects.equals(projectVersion, other.projectVersion);
    }

    Map<String, Object> toJson() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("apiUrl", apiUrl);
        json.put("frontendUrl", frontendUrl);
        json.put("projectId", projectId);
        json.put("projectName", projectName);
        json.put("projectVersion", projectVersion);
        json.put("synchronous", synchronous);
        return json;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof DependencyTrackUpload upload && Objects.equals(apiUrl, upload.apiUrl)
                && Objects.equals(frontendUrl, upload.frontendUrl) && Objects.equals(projectId, upload.projectId)
                && Objects.equals(projectName, upload.projectName) && Objects.equals(projectVersion, upload.projectVersion)
                && synchronous == upload.synchronous;
    }

    @Override
    public int hashCode() {
        return Objects.hash(apiUrl, frontendUrl, projectId, projectName, projectVersion, synchronous);
    }

    @Override
    public String toString() {
        return "DependencyTrackUpload[" + toJson() + "]";
    }
}
