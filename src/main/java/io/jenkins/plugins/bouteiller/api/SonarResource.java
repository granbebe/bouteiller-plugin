package io.jenkins.plugins.bouteiller.api;

import hudson.model.Job;
import io.jenkins.plugins.bouteiller.BouteillerConfiguration;
import io.jenkins.plugins.bouteiller.sonar.SonarIndex;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import jenkins.model.Jenkins;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;

/** {@code GET /sonar/analyses}: the index of the SonarQube analyses, limited to the jobs the user can read. */
final class SonarResource {
    private SonarResource() {}

    static void serve(StaplerRequest2 request, StaplerResponse2 response) throws IOException {
        if (!request.getRestOfPath().equals("/analyses")) {
            JsonResponses.error(response, HttpServletResponse.SC_NOT_FOUND, "no such resource");
            return;
        }
        if (!request.getMethod().equals("GET")) {
            JsonResponses.methodNotAllowed(response, "GET");
            return;
        }
        if (!BouteillerConfiguration.get().isSonarEnabled()) {
            JsonResponses.error(response, HttpServletResponse.SC_NOT_FOUND, "SonarQube analyses are turned off");
            return;
        }
        List<Map<String, Object>> jobs = new ArrayList<>();
        // By name, so that the answer is stable.
        for (var entry : new TreeMap<>(SonarIndex.get().all()).entrySet()) {
            // Null without the Item/Read permission: the job does not exist for this user.
            if (Jenkins.get().getItemByFullName(entry.getKey(), Job.class) == null) {
                continue;
            }
            Map<String, Object> job = new LinkedHashMap<>();
            job.put("job", entry.getKey());
            job.put("analyses", entry.getValue().stream().map(SonarIndex.Entry::toJson).toList());
            jobs.add(job);
        }
        JsonResponses.send(response, HttpServletResponse.SC_OK, Map.of("jobs", jobs));
    }
}
