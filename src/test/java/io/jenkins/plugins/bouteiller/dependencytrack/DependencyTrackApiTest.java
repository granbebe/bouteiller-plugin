package io.jenkins.plugins.bouteiller.dependencytrack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.Launcher;
import hudson.matrix.AxisList;
import hudson.matrix.MatrixProject;
import hudson.matrix.TextAxis;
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
import org.jenkinsci.plugins.DependencyTrack.ResultLinkAction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/** {@code /dependency-track/uploads} and the index behind it. */
@WithJenkins
class DependencyTrackApiTest {
    private static final String API = "https://dt-api.example.com";
    private static final String FRONTEND = "https://dt.example.com";
    private static final String UUID = "5d009e1b-16f7-444c-9128-aec1028097bb";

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

    /** Asynchronous upload to a project designated by UUID: only the log tells it. */
    private static TestBuilder asynchronous(String uuid) {
        return new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener) {
                listener.getLogger().println("[DependencyTrack] Publishing artifact \"bom.json\" to Dependency-Track - " + API);
                listener.getLogger().println("[DependencyTrack] The artifact was successfully published. You may now navigate to "
                        + FRONTEND + "/projects/" + uuid + " to view the results.");
                return true;
            }
        };
    }

    /** Synchronous upload by name and version: the action of the plugin tells the project. */
    private static TestBuilder synchronous(String name, String version) {
        return new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener) {
                listener.getLogger().println("[DependencyTrack] Publishing artifact \"bom.json\" to Dependency-Track - " + API);
                listener.getLogger().println("[DependencyTrack] The artifact was successfully published. You may now navigate to "
                        + FRONTEND + "/projects/ to view the results.");
                listener.getLogger().println("[DependencyTrack] Looking up id of newly created project with name \"" + name
                        + "\" and version \"" + version + "\"");
                ResultLinkAction action = new ResultLinkAction(FRONTEND, UUID);
                action.setProjectName(name);
                action.setProjectVersion(version);
                build.addAction(action);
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
        return (List<Map<String, Object>>) get("dependency-track/uploads", user, token, 200).get("jobs");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> firstUpload(Map<String, Object> job) {
        return ((List<Map<String, Object>>) job.get("uploads")).get(0);
    }

    @Test
    void synchronousAndAsynchronousUploads() throws Exception {
        FreeStyleProject backend = j.createFreeStyleProject("portal-backend");
        backend.getBuildersList().add(synchronous("Portal backend", "stable"));
        j.buildAndAssertSuccess(backend);
        FreeStyleProject front = j.createFreeStyleProject("portal-front");
        front.getBuildersList().add(asynchronous(UUID));
        j.buildAndAssertSuccess(front);
        FreeStyleProject other = j.createFreeStyleProject("docs");
        j.buildAndAssertSuccess(other);

        List<Map<String, Object>> jobs = jobs("alice", aliceToken);
        assertEquals(List.of("portal-backend", "portal-front"), jobs.stream().map(job -> job.get("job")).toList());
        Map<String, Object> sync = firstUpload(jobs.get(0));
        assertEquals(API, sync.get("apiUrl"));
        assertEquals(FRONTEND, sync.get("frontendUrl"));
        assertEquals(UUID, sync.get("projectId"));
        assertEquals("Portal backend", sync.get("projectName"));
        assertEquals("stable", sync.get("projectVersion"));
        assertEquals(Boolean.TRUE, sync.get("synchronous"));
        assertEquals(1L, sync.get("build"));
        Map<String, Object> async = firstUpload(jobs.get(1));
        assertEquals(UUID, async.get("projectId"));
        assertEquals(null, async.get("projectName"));
        assertEquals(Boolean.FALSE, async.get("synchronous"));

        // Without Item/Read, the jobs do not exist for the user.
        assertTrue(jobs("bob", bobToken).isEmpty());
    }

    @Test
    void laterBuildReplacesTheEntryAndRenameFollows() throws Exception {
        FreeStyleProject job = j.createFreeStyleProject("shop");
        job.getBuildersList().add(asynchronous(UUID));
        j.buildAndAssertSuccess(job);
        j.buildAndAssertSuccess(job);
        Map<String, Object> upload = firstUpload(jobs("alice", aliceToken).get(0));
        assertEquals(2L, upload.get("build"));
        job.renameTo("shop-stable");
        assertEquals("shop-stable", jobs("alice", aliceToken).get(0).get("job"));
        job.delete();
        assertTrue(jobs("alice", aliceToken).isEmpty());
    }

    @Test
    void configurationsOfAMatrixProjectAreRecordedOnTheProject() throws Exception {
        // Each configuration uploads; the upload is recorded on the build of the project, the job users see.
        MatrixProject project = j.createProject(MatrixProject.class, "matrix");
        project.setAxes(new AxisList(new TextAxis("jdk", "21", "25")));
        project.getBuildersList().add(asynchronous(UUID));
        j.buildAndAssertSuccess(project);
        List<Map<String, Object>> jobs = jobs("alice", aliceToken);
        assertEquals(List.of("matrix"), jobs.stream().map(job -> job.get("job")).toList());
        assertEquals(1L, firstUpload(jobs.get(0)).get("build"));
    }

    @Test
    void featureAndSetting() throws Exception {
        @SuppressWarnings("unchecked")
        List<String> features = (List<String>) get("info", "alice", aliceToken, 200).get("features");
        assertTrue(features.contains("dependency-track"), features.toString());
        BouteillerConfiguration.get().setDependencyTrackEnabled(false);
        get("dependency-track/uploads", "alice", aliceToken, 404);
        FreeStyleProject job = j.createFreeStyleProject("off");
        job.getBuildersList().add(asynchronous(UUID));
        j.buildAndAssertSuccess(job);
        BouteillerConfiguration.get().setDependencyTrackEnabled(true);
        assertTrue(jobs("alice", aliceToken).isEmpty(), "nothing recorded while turned off");
    }
}
