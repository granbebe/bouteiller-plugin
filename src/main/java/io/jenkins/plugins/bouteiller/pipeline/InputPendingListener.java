package io.jenkins.plugins.bouteiller.pipeline;

import hudson.Extension;
import hudson.model.Queue;
import hudson.model.Run;
import io.jenkins.plugins.bouteiller.BouteillerConfiguration;
import io.jenkins.plugins.bouteiller.EventType;
import io.jenkins.plugins.bouteiller.push.BuildEventListener;
import io.jenkins.plugins.bouteiller.push.PushDispatcher;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jenkinsci.plugins.workflow.flow.GraphListener;
import org.jenkinsci.plugins.workflow.graph.FlowNode;
import org.jenkinsci.plugins.workflow.support.steps.input.InputStep;
import org.jenkinsci.plugins.workflow.support.steps.input.InputStepExecution;

/**
 * "Input pending": a new {@code input} step in the flow graph of any Pipeline build.
 *
 * <p>The node appears just before the step registers its execution on the build: the event is built once it is there,
 * off the thread of the Pipeline. A build resumed after a restart adds no node, so its pending inputs are not notified
 * again. Loaded only when Pipeline and the input step are installed ({@code optional}).
 */
@Extension(optional = true)
public final class InputPendingListener implements GraphListener {
    private static final Logger LOGGER = Logger.getLogger(InputPendingListener.class.getName());

    /** How long to wait for the execution of the step: it registers within milliseconds. */
    private static final long WAIT_MILLIS = 5_000;

    private static final long POLL_MILLIS = 100;

    @Override
    public void onNewHead(FlowNode node) {
        if (!StageGraph.isInputStep(node) || !BouteillerConfiguration.get().isPushEnabled()) {
            return;
        }
        Run<?, ?> run;
        try {
            Queue.Executable executable = node.getExecution().getOwner().getExecutable();
            if (!(executable instanceof Run<?, ?> owner)) {
                return;
            }
            run = owner;
        } catch (IOException e) {
            LOGGER.log(Level.FINE, "No build for " + node, e);
            return;
        }
        long occurredAt = System.currentTimeMillis();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MILLIS);
        // Checked on the push threads, never on the thread of the Pipeline; each check that finds nothing schedules the
        // next one instead of sleeping, so that no push thread is held while waiting.
        PushDispatcher.get().schedule(() -> check(run, node, occurredAt, deadline), 0);
    }

    /** A scheduled task: its exception would otherwise be swallowed by its future. */
    private static void check(Run<?, ?> run, FlowNode node, long occurredAt, long deadline) {
        try {
            checkNow(run, node, occurredAt, deadline);
        } catch (InterruptedException e) {
            // The push threads are stopping (Jenkins shutting down): no event.
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            LOGGER.log(Level.WARNING, "Cannot build an event of " + run.getParent().getFullName(), e);
        }
    }

    /** Publishes the event once the execution of the step is there; gives up after {@link #WAIT_MILLIS}. */
    private static void checkNow(Run<?, ?> run, FlowNode node, long occurredAt, long deadline)
            throws InterruptedException {
        InputStepExecution execution = PendingInputs.executionOf(run, node);
        if (execution == null) {
            if (System.nanoTime() <= deadline) {
                PushDispatcher.get().schedule(() -> check(run, node, occurredAt, deadline), POLL_MILLIS);
            }
            return;
        }
        PushDispatcher.get().publish(run.getParent(), () -> {
            if (execution.isSettled()) {
                return null;
            }
            InputStep input = execution.getInput();
            return BuildEventListener.event(
                    run,
                    EventType.INPUT_PENDING,
                    null,
                    execution.getId(),
                    input.getMessage(),
                    !input.getParameters().isEmpty(),
                    occurredAt);
        });
    }
}
