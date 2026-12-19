package io.jenkins.plugins.bouteiller.pipeline;

import hudson.console.AnnotatedLargeText;
import hudson.model.Run;
import io.jenkins.plugins.bouteiller.sonar.SonarAnalysis;
import io.jenkins.plugins.bouteiller.sonar.SonarLogScanner;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import org.jenkinsci.plugins.workflow.actions.LogAction;
import org.jenkinsci.plugins.workflow.flow.FlowExecution;
import org.jenkinsci.plugins.workflow.graph.FlowNode;
import org.jenkinsci.plugins.workflow.graphanalysis.DepthFirstScanner;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;

/**
 * The SonarQube analyses of a completed Pipeline build, read on the controller from the end of the log of each step
 * that printed something: a scanner prints its two lines at the end of its analysis, which ends its step in most
 * builds ({@code sh 'mvn verify sonar:sonar'}, {@code sh 'sonar-scanner'}). Reading only the end bounds the cost for
 * builds with huge logs; lines printed by the same step after more than {@link #TAIL} bytes are missed.
 *
 * <p>A Pipeline of thousands of steps would still read megabytes: the steps are read from the last one backwards, and
 * reading stops after {@link #BUDGET} bytes in all, so the analyses of the earliest steps of such a build are missed
 * (scanners usually run late in a build). Every step that printed something is read, whatever its kind: a scanner can
 * print through {@code sh}, {@code bat}, {@code powershell}, but also a step of another plugin.
 */
public final class PipelineSonarLogs {
    /** Bytes read at the end of the log of each step. */
    static final int TAIL = 64 * 1024;

    /** Bytes read in all for one build: 256 full tails. */
    static final long BUDGET = 16L * 1024 * 1024;

    private PipelineSonarLogs() {}

    /** The analyses of a Pipeline build, in the order of its steps; empty for another build. */
    public static List<SonarAnalysis> analyses(Run<?, ?> run) throws IOException {
        return analyses(run, BUDGET);
    }

    /** Same as {@link #analyses(Run)}, reading at most {@code budget} bytes; replaced in tests. */
    static List<SonarAnalysis> analyses(Run<?, ?> run, long budget) throws IOException {
        if (!(run instanceof WorkflowRun workflow)) {
            return List.of();
        }
        FlowExecution execution = workflow.getExecution();
        if (execution == null) {
            return List.of();
        }
        // In the order the steps ran (node identifiers are increasing numbers), so that analyses keep that order; read
        // from the last step backwards, so that the budget keeps the latest ones.
        List<FlowNode> nodes = new ArrayList<>(new DepthFirstScanner().allNodes(execution));
        nodes.sort(Comparator.comparingLong(PipelineSonarLogs::order).reversed());
        List<List<SonarAnalysis>> perStep = new ArrayList<>();
        long left = budget;
        for (FlowNode node : nodes) {
            if (left <= 0) {
                break;
            }
            LogAction log = node.getPersistentAction(LogAction.class);
            if (log != null) {
                AnnotatedLargeText<?> text = log.getLogText();
                long read = Math.min(text.length(), Math.min(TAIL, left));
                left -= read;
                perStep.add(scan(text, read));
            }
        }
        Collections.reverse(perStep);
        List<SonarAnalysis> analyses = new ArrayList<>();
        perStep.forEach(analyses::addAll);
        return analyses;
    }

    private static long order(FlowNode node) {
        try {
            return Long.parseLong(node.getId());
        } catch (NumberFormatException e) {
            return Long.MAX_VALUE;
        }
    }

    /** The analyses in the last {@code tail} bytes of the log of a step. */
    private static List<SonarAnalysis> scan(AnnotatedLargeText<?> text, long tail) throws IOException {
        long length = text.length();
        if (length == 0 || tail <= 0) {
            return List.of();
        }
        long start = Math.max(0, length - tail);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream((int) (length - start));
        // The offset after the bytes read: none read when the log is gone (build deleted meanwhile).
        if (text.writeRawLogTo(start, bytes) <= start) {
            return List.of();
        }
        String[] lines = bytes.toString(StandardCharsets.UTF_8).split("\r?\n", -1);
        SonarLogScanner scanner = new SonarLogScanner();
        // A tail starting inside a line: its first line is partial.
        for (int index = start > 0 ? 1 : 0; index < lines.length; index++) {
            scanner.line(lines[index]);
        }
        return scanner.finish();
    }
}
