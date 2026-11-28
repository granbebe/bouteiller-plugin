package io.jenkins.plugins.bouteiller.sonar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleProject;
import hudson.model.Item;
import io.jenkins.plugins.bouteiller.BouteillerConfiguration;
import io.jenkins.plugins.bouteiller.TestSupport;
import io.jenkins.plugins.bouteiller.util.Json;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import jenkins.model.Jenkins;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.MockFolder;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/** {@code /sonar/analyses}, {@code /job/{path}/{n}/sonar} and the index behind them. */
@WithJenkins
class SonarApiTest {
    private static final String SERVER = "https://sonar.example.com";

    private JenkinsRule j;
    private String aliceToken;
    private String bobToken;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER).everywhere().to("admin")
                .grant(Jenkins.READ).everywhere().to("alice", "bob")
                .grant(Item.READ).everywhere().to("alice"));
        aliceToken = TestSupport.apiToken("alice");
        bobToken = TestSupport.apiToken("bob");
    }

    /** A build printing the end of an analysis of `project`, with task `task`. */
    private static TestBuilder analyzing(String project, String task) {
        return new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener) {
                listener.getLogger().println("[INFO] ANALYSIS SUCCESSFUL, you can find the results at: " + SERVER
                        + "/dashboard?id=" + project);
                listener.getLogger().println("[INFO] More about the report processing at " + SERVER
                        + "/api/ce/task?id=" + task);
                return true;
            }
        };
    }

    private Map<String, Object> get(String path, String user, String token, int status) throws Exception {
        HttpResponse<String> response = TestSupport.call(j.getURL(), "GET", "bouteiller/api/v1/" + path, user, token, null);
        assertEquals(status, response.statusCode(), response.body());
        return Json.parseObject(response.body());
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> jobs(String user, String token) throws Exception {
        return (List<Map<String, Object>>) get("sonar/analyses", user, token, 200).get("jobs");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> analysesOf(Map<String, Object> job) {
        return (List<Map<String, Object>>) job.get("analyses");
    }

    @Test
    void indexOfTheJobs() throws Exception {
        MockFolder folder = j.createFolder("team");
        FreeStyleProject engine = folder.createProject(FreeStyleProject.class, "engine");
        engine.getBuildersList().add(analyzing("com.example:engine", "T1"));
        j.buildAndAssertSuccess(engine);
        engine.getBuildersList().replace(analyzing("com.example:engine", "T2"));
        j.buildAndAssertSuccess(engine);
        FreeStyleProject manual = j.createFreeStyleProject("manual");
        manual.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener) {
                return true;
            }
        });
        j.buildAndAssertSuccess(manual);

        List<Map<String, Object>> jobs = jobs("alice", aliceToken);
        assertEquals(1, jobs.size(), String.valueOf(jobs));
        assertEquals("team/engine", jobs.get(0).get("job"));
        // The last analysis of the project, from the second build.
        Map<String, Object> analysis = analysesOf(jobs.get(0)).get(0);
        assertEquals(1, analysesOf(jobs.get(0)).size());
        assertEquals(SERVER, analysis.get("serverUrl"));
        assertEquals("com.example:engine", analysis.get("projectKey"));
        assertEquals("T2", analysis.get("ceTaskId"));
        assertEquals(2L, analysis.get("build"));
        assertTrue(analysis.containsKey("branch"));
        assertTrue((Long) analysis.get("analyzedAt") > 0);

        // The analyses of a build.
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> ofBuild = (List<Map<String, Object>>) get("job/team/job/engine/1/sonar", "alice", aliceToken, 200)
                .get("analyses");
        assertEquals("T1", ofBuild.get(0).get("ceTaskId"));
        assertEquals(List.of(), get("job/manual/1/sonar", "alice", aliceToken, 200).get("analyses"));
    }

    @Test
    void onlyTheJobsTheUserCanRead() throws Exception {
        FreeStyleProject engine = j.createFreeStyleProject("engine");
        engine.getBuildersList().add(analyzing("engine", "T1"));
        j.buildAndAssertSuccess(engine);
        assertEquals(1, jobs("alice", aliceToken).size());
        assertEquals(List.of(), jobs("bob", bobToken));
        get("job/engine/1/sonar", "bob", bobToken, 404);
    }

    @Test
    void jobsRenamedMovedAndDeleted() throws Exception {
        MockFolder folder = j.createFolder("team");
        FreeStyleProject engine = folder.createProject(FreeStyleProject.class, "engine");
        engine.getBuildersList().add(analyzing("engine", "T1"));
        j.buildAndAssertSuccess(engine);

        engine.renameTo("core");
        assertEquals("team/core", jobs("alice", aliceToken).get(0).get("job"));
        folder.renameTo("platform");
        assertEquals("platform/core", jobs("alice", aliceToken).get(0).get("job"));

        folder.delete();
        assertEquals(List.of(), jobs("alice", aliceToken));
        assertTrue(SonarIndex.get().all().isEmpty());
    }

    @Test
    void turnedOff() throws Exception {
        BouteillerConfiguration.get().setSonarEnabled(false);
        FreeStyleProject engine = j.createFreeStyleProject("engine");
        engine.getBuildersList().add(analyzing("engine", "T1"));
        j.buildAndAssertSuccess(engine);
        assertTrue(SonarIndex.get().all().isEmpty());
        get("sonar/analyses", "alice", aliceToken, 404);
        @SuppressWarnings("unchecked")
        List<String> features = (List<String>) get("info", "alice", aliceToken, 200).get("features");
        assertFalse(features.contains("sonar"));

        BouteillerConfiguration.get().setSonarEnabled(true);
        @SuppressWarnings("unchecked")
        List<String> enabled = (List<String>) get("info", "alice", aliceToken, 200).get("features");
        assertTrue(enabled.contains("sonar"));
    }
}
