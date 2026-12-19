package io.jenkins.plugins.bouteiller.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.jenkins.plugins.bouteiller.sonar.SonarAnalysis;
import java.util.List;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/** The bound on the bytes read in the logs of the steps of a Pipeline build. */
@WithJenkins
class PipelineSonarLogsTest {
    private static final String RESULTS =
            "ANALYSIS SUCCESSFUL, you can find the results at: https://sonar.example.com/dashboard?id=";

    private JenkinsRule j;

    @BeforeEach
    void setUp(JenkinsRule rule) {
        j = rule;
    }

    private static List<String> keys(List<SonarAnalysis> analyses) {
        return analyses.stream().map(SonarAnalysis::getProjectKey).toList();
    }

    @Test
    void budgetKeepsTheLatestStepsInTheirOrder() throws Exception {
        WorkflowJob job = j.createProject(WorkflowJob.class, "pipeline");
        job.setDefinition(new CpsFlowDefinition("echo '" + RESULTS + "first'\n"
                + "echo('x' * 4096)\n"
                + "echo '" + RESULTS + "second'\n"
                + "echo '" + RESULTS + "third'\n", true));
        WorkflowRun run = j.buildAndAssertSuccess(job);

        assertEquals(List.of("first", "second", "third"), keys(PipelineSonarLogs.analyses(run)));
        // The last two steps fit; the filler step exhausts the budget before the first one is read.
        assertEquals(List.of("second", "third"), keys(PipelineSonarLogs.analyses(run, 2 * 1024)));
    }
}
