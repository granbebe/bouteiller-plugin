package io.jenkins.plugins.bouteiller.sonar;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import hudson.console.ConsoleNote;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds SonarQube analyses in the lines of a log. Every scanner (Maven, Gradle, CLI, .NET, npm) ends an analysis with
 * the same two lines, whatever its prefix ({@code [INFO] }, {@code 17:40:51.961 INFO  }, {@code INFO: }):
 *
 * <pre>
 * ANALYSIS SUCCESSFUL, you can find the results at: https://sonar.example.com/dashboard?id=app&amp;branch=main
 * More about the report processing at https://sonar.example.com/api/ce/task?id=AXyz
 * </pre>
 *
 * One scanner per log stream: not thread-safe. A line costs a substring search, and nothing more unless it matches.
 */
public final class SonarLogScanner {
    private static final String RESULTS = "ANALYSIS SUCCESSFUL, you can find the results at: ";
    private static final String PROCESSING = "More about the report processing at ";
    private static final Pattern ANSI = Pattern.compile("\u001B\\[[0-9;?]*[A-Za-z]");
    private static final Pattern URL_END = Pattern.compile("\\s");
    /** Quotes and punctuation around an address quoted in a log (for instance the trace of {@code sh}). */
    private static final Pattern URL_TRAILER = Pattern.compile("['\"()<>\\[\\],;.]+$");
    private static final String DASHBOARD_PATH = "/dashboard";
    private static final String TASK_PATH = "/api/ce/task";

    private final List<SonarAnalysis> analyses = new ArrayList<>();
    /** The dashboard line of the current analysis, until its task line. */
    private SonarAnalysis pending;

    /** Reads one line, without its end of line; whether it was a line of the end of an analysis. */
    public boolean line(String line) {
        if (line.indexOf(RESULTS) < 0 && line.indexOf(PROCESSING) < 0) {
            return false;
        }
        String text = ANSI.matcher(ConsoleNote.removeNotes(line)).replaceAll("");
        String results = urlAfter(text, RESULTS);
        if (results != null) {
            SonarAnalysis analysis = dashboard(results);
            // The same line twice (a log quoting it, then the scanner printing it) is one analysis.
            if (analysis != null && pending != null && analysis.isSameAs(pending)) {
                return true;
            }
            flush();
            pending = analysis;
            return true;
        }
        String processing = urlAfter(text, PROCESSING);
        if (processing != null && pending != null) {
            String[] task = task(processing);
            // The task of another server would not be the one of this analysis.
            if (task != null && task[0].equals(pending.getServerUrl())) {
                pending = new SonarAnalysis(pending.getServerUrl(), pending.getProjectKey(), pending.getBranch(),
                        pending.getPullRequest(), task[1]);
            }
            flush();
        }
        return true;
    }

    /** The analyses complete so far: the last one may still get its task line. */
    public List<SonarAnalysis> completed() {
        return List.copyOf(analyses);
    }

    /** At the end of the log: all the analyses, the last one included even without its task line. */
    public List<SonarAnalysis> finish() {
        flush();
        return List.copyOf(analyses);
    }

    private void flush() {
        if (pending != null) {
            analyses.add(pending);
            pending = null;
        }
    }

    @CheckForNull
    private static String urlAfter(String text, String marker) {
        int start = text.indexOf(marker);
        if (start < 0) {
            return null;
        }
        String rest = text.substring(start + marker.length()).trim();
        Matcher end = URL_END.matcher(rest);
        String url = end.find() ? rest.substring(0, end.start()) : rest;
        return URL_TRAILER.matcher(url).replaceFirst("");
    }

    /** The analysis of {@code <server>/dashboard?id=<key>[&branch=…|&pullRequest=…]}, {@code null} for another URL. */
    @CheckForNull
    static SonarAnalysis dashboard(String url) {
        Parsed parsed = Parsed.of(url, DASHBOARD_PATH);
        if (parsed == null) {
            return null;
        }
        String key = parsed.query.get("id");
        if (key == null || key.isEmpty()) {
            return null;
        }
        return new SonarAnalysis(parsed.server, key, parsed.query.get("branch"), parsed.query.get("pullRequest"), null);
    }

    /** Server and identifier of {@code <server>/api/ce/task?id=<id>}, {@code null} for another URL. */
    @CheckForNull
    static String[] task(String url) {
        Parsed parsed = Parsed.of(url, TASK_PATH);
        String id = parsed == null ? null : parsed.query.get("id");
        return id == null || id.isEmpty() ? null : new String[] {parsed.server, id};
    }

    /** An HTTP(S) URL ending with a given path: the server before it and the decoded query parameters. */
    private record Parsed(String server, Map<String, String> query) {
        @CheckForNull
        static Parsed of(String url, String path) {
            URI uri;
            try {
                uri = new URI(url);
            } catch (URISyntaxException e) {
                return null;
            }
            String scheme = uri.getScheme();
            String rawPath = uri.getRawPath();
            if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                    || uri.getRawAuthority() == null || rawPath == null || !rawPath.endsWith(path)) {
                return null;
            }
            String server = scheme.toLowerCase() + "://" + uri.getRawAuthority()
                    + rawPath.substring(0, rawPath.length() - path.length());
            Map<String, String> query = new HashMap<>();
            String rawQuery = uri.getRawQuery();
            if (rawQuery != null) {
                for (String parameter : rawQuery.split("&")) {
                    int equals = parameter.indexOf('=');
                    if (equals > 0) {
                        query.putIfAbsent(decode(parameter.substring(0, equals)), decode(parameter.substring(equals + 1)));
                    }
                }
            }
            return new Parsed(server, query);
        }

        private static String decode(String value) {
            try {
                return URLDecoder.decode(value, StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                return value;
            }
        }
    }
}
