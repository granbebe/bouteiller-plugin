package io.jenkins.plugins.bouteiller.dependencytrack;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import hudson.console.ConsoleNote;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the lines the Jenkins Dependency-Track plugin prints, in English or German, the languages of its messages
 * (before version 5.2, the publishing line has no artifact name):
 *
 * <pre>
 * [DependencyTrack] Publishing artifact "bom.json" to Dependency-Track - https://dtrack-api.example.com
 * [DependencyTrack] The artifact was successfully published. You may now navigate to https://dtrack.example.com/projects/1f2… to view the results.
 * [DependencyTrack] Looking up id of newly created project with name "shop" and version "beta"
 * </pre>
 *
 * The UUID of the success line is empty when the job designates the project by name and version; the lookup line only
 * appears in synchronous mode. Not thread-safe; one scanner per log.
 */
public final class DependencyTrackLogScanner {
    private static final String PREFIX = "[DependencyTrack] ";
    private static final Pattern ANSI = Pattern.compile("\u001B\\[[0-9;?]*[A-Za-z]");
    private static final Pattern PUBLISHING = Pattern.compile("(?:Publishing artifact|Hochladen von Artefakt)(?: \".*\")? (?:to|in) Dependency-Track - (\\S+)");
    private static final Pattern SUCCESS = Pattern.compile("(https?://\\S+?)/projects/([0-9a-fA-F-]{36})?(?=\\s|$)");
    private static final Pattern LOOKUP = Pattern.compile("with name \"(.*)\" and version \"(.*)\"");

    @CheckForNull
    private String apiUrl;
    @CheckForNull
    private String frontendUrl;
    @CheckForNull
    private String projectId;
    @CheckForNull
    private String projectName;
    @CheckForNull
    private String projectVersion;
    private boolean published;

    /** Reads one line, without its end of line. */
    public void line(String line) {
        if (line.indexOf(PREFIX) < 0) {
            return;
        }
        String text = ANSI.matcher(ConsoleNote.removeNotes(line)).replaceAll("");
        text = text.substring(text.indexOf(PREFIX) + PREFIX.length());
        Matcher publishing = PUBLISHING.matcher(text);
        if (publishing.find()) {
            // A new upload (a job may upload a BOM, then a VEX, or several BOMs): the last one wins.
            apiUrl = trimSlash(publishing.group(1));
            return;
        }
        Matcher success = SUCCESS.matcher(text);
        if (success.find() && (text.contains("successfully published") || text.contains("erfolgreich hochgeladen"))) {
            frontendUrl = trimSlash(success.group(1));
            projectId = success.group(2);
            published = true;
            return;
        }
        Matcher lookup = LOOKUP.matcher(text);
        if (lookup.find()) {
            projectName = lookup.group(1);
            projectVersion = lookup.group(2);
        }
    }

    private static String trimSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    /** The upload found, or {@code null} when the log shows no successful upload. */
    @CheckForNull
    public DependencyTrackUpload upload() {
        if (!published) {
            return null;
        }
        // The lookup line is only printed in synchronous mode.
        return new DependencyTrackUpload(apiUrl, frontendUrl, projectId, projectName, projectVersion, projectName != null);
    }
}
