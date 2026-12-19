package io.jenkins.plugins.bouteiller.sonar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.Launcher;
import hudson.matrix.AxisList;
import hudson.matrix.MatrixBuild;
import hudson.matrix.MatrixProject;
import hudson.matrix.TextAxis;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Label;
import hudson.model.Run;
import java.util.List;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/** Analyses found in the logs of real builds of each kind of job. */
@WithJenkins
class SonarAnalysesTest {
    private static final String RESULTS =
            "ANALYSIS SUCCESSFUL, you can find the results at: https://sonar.example.com/dashboard?id=";
    private static final String PROCESSING =
            "More about the report processing at https://sonar.example.com/api/ce/task?id=";

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    private static SonarAnalysis analysis(String key, String task) {
        return new SonarAnalysis("https://sonar.example.com", key, null, null, task);
    }

    private static List<SonarAnalysis> analyses(Run<?, ?> run) {
        SonarAnalysesAction action = run.getAction(SonarAnalysesAction.class);
        return action == null ? null : action.getAnalyses();
    }

    /** Prints lines to the log of the build, as a scanner run by the build would. */
    private static TestBuilder printing(String... lines) {
        return new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener) {
                for (String line : lines) {
                    listener.getLogger().println(line);
                }
                return true;
            }
        };
    }

    @Test
    void freestyle() throws Exception {
        FreeStyleProject project = j.createFreeStyleProject("app");
        project.getBuildersList().add(printing("[INFO] Analyzing", RESULTS + "app", "[INFO] Note", PROCESSING + "T1",
                "[INFO] BUILD SUCCESS"));
        FreeStyleBuild build = j.buildAndAssertSuccess(project);
        assertEquals(List.of(analysis("app", "T1")), analyses(build));
        // The log passes through unchanged.
        j.assertLogContains(PROCESSING + "T1", build);

        // Kept with the build.
        j.jenkins.reload();
        assertEquals(List.of(analysis("app", "T1")),
                analyses(j.jenkins.getItemByFullName("app", FreeStyleProject.class).getBuildByNumber(1)));
    }

    @Test
    void freestyleWithoutAnalysis() throws Exception {
        FreeStyleProject project = j.createFreeStyleProject("docs");
        project.getBuildersList().add(printing("[INFO] BUILD SUCCESS"));
        assertNull(analyses(j.buildAndAssertSuccess(project)));
    }

    @Test
    void lastAnalysisWithoutTaskLine() throws Exception {
        // The task line may be missing (another scanner version, log truncated): the analysis is kept, found when the
        // log closes, after the build was saved.
        FreeStyleProject project = j.createFreeStyleProject("app");
        project.getBuildersList().add(printing(RESULTS + "app"));
        j.buildAndAssertSuccess(project);
        j.jenkins.reload();
        assertEquals(List.of(analysis("app", null)),
                analyses(j.jenkins.getItemByFullName("app", FreeStyleProject.class).getBuildByNumber(1)));
    }

    @Test
    void configurationsOfAMatrixProject() throws Exception {
        // Each configuration prints its analysis; all are recorded on the build of the project, the one users see.
        // The same task printed twice (as a Maven project repeats the lines of its modules) is recorded once.
        MatrixProject project = j.createProject(MatrixProject.class, "matrix");
        project.setAxes(new AxisList(new TextAxis("jdk", "21", "25")));
        project.getBuildersList().add(new TestBuilder() {
            @Override
            public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener) {
                String jdk = build.getBuildVariables().get("jdk");
                listener.getLogger().println(RESULTS + "matrix-" + jdk);
                listener.getLogger().println(PROCESSING + "T" + jdk);
                listener.getLogger().println(RESULTS + "shared");
                listener.getLogger().println(PROCESSING + "S");
                return true;
            }
        });
        MatrixBuild build = j.buildAndAssertSuccess(project);
        List<SonarAnalysis> found = analyses(build);
        assertEquals(3, found.size(), String.valueOf(found));
        assertEquals(1, found.stream().filter(analysis("shared", "S")::equals).count());
        for (var run : build.getExactRuns()) {
            assertNull(analyses(run), "configuration " + run);
        }
    }

    private WorkflowRun pipeline(String script) throws Exception {
        WorkflowJob job = j.createProject(WorkflowJob.class, "pipeline");
        job.setDefinition(new CpsFlowDefinition(script, true));
        WorkflowRun run = j.buildAndAssertSuccess(job);
        // The logs of the steps are read off the thread that completed the build.
        SonarRunListener.awaitScans();
        return run;
    }

    @Test
    void pipelineLinesOfSeparateSteps() throws Exception {
        // Each step is read on its own, so that the lines of parallel branches never mix: a task line printed by
        // another step than its analysis is not paired with it (scanners print both in the same step).
        WorkflowRun run = pipeline("echo 'compiling'\n"
                + "echo '" + RESULTS + "app'\n"
                + "echo '" + PROCESSING + "T1'\n"
                + "echo '" + RESULTS + "lib'\n");
        assertEquals(List.of(analysis("app", null), analysis("lib", null)), analyses(run));
    }

    @Test
    void pipelineParallelBranches() throws Exception {
        WorkflowRun run = pipeline("parallel app: {\n"
                + "  echo('" + RESULTS + "app\\n" + PROCESSING + "T1')\n"
                + "}, lib: {\n"
                + "  echo('" + RESULTS + "lib\\n" + PROCESSING + "T2')\n"
                + "}\n");
        List<SonarAnalysis> found = analyses(run);
        assertEquals(2, found.size(), String.valueOf(found));
        assertTrue(found.contains(analysis("app", "T1")), String.valueOf(found));
        assertTrue(found.contains(analysis("lib", "T2")), String.valueOf(found));
    }

    @Test
    void pipelineWithinOneStep() throws Exception {
        // Both lines in the output of a single step, the usual case of sh 'mvn sonar:sonar'.
        WorkflowRun run = pipeline("echo('[INFO] scanning\\n" + RESULTS + "app\\n" + PROCESSING + "T1\\n[INFO] done')");
        assertEquals(List.of(analysis("app", "T1")), analyses(run));
    }

    @Test
    void pipelineShellStepOnAnAgent() throws Exception {
        // The output of a shell step on an agent (another JVM): read on the controller once the build completes. The
        // trace of sh quotes the lines before printing them.
        j.createOnlineSlave(Label.get("remote"));
        WorkflowRun run = pipeline("node('remote') {\n"
                + "  if (isUnix()) {\n"
                + "    sh 'echo \"" + RESULTS + "app\"; echo \"" + PROCESSING + "T1\"'\n"
                + "  } else {\n"
                + "    bat '@echo " + RESULTS + "app\\r\\n@echo " + PROCESSING + "T1'\n"
                + "  }\n"
                + "}\n");
        assertEquals(List.of(analysis("app", "T1")), analyses(run));
    }

    @Test
    void pipelineAnalysesKeptWithTheBuild() throws Exception {
        // Recorded after the build completed, possibly after its last save: saved again.
        pipeline("echo('" + RESULTS + "app\\n" + PROCESSING + "T1')");
        j.jenkins.reload();
        assertEquals(List.of(analysis("app", "T1")),
                analyses(j.jenkins.getItemByFullName("pipeline", WorkflowJob.class).getBuildByNumber(1)));
    }

    @Test
    void pipelineReadsOnlyTheEndOfEachStep() throws Exception {
        // Documented limit: lines followed by more than 64 KB of output of the same step are missed.
        WorkflowRun run = pipeline("echo('" + RESULTS + "app\\n" + PROCESSING + "T1\\n' + 'x' * (70 * 1024))");
        assertNull(analyses(run));
    }
}
