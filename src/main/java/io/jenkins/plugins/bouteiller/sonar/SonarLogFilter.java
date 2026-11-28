package io.jenkins.plugins.bouteiller.sonar;

import hudson.Extension;
import hudson.console.ConsoleLogFilter;
import hudson.console.LineTransformationOutputStream;
import hudson.model.AbstractBuild;
import hudson.model.Run;
import io.jenkins.plugins.bouteiller.BouteillerConfiguration;
import java.io.IOException;
import java.io.OutputStream;
import java.io.Serializable;
import java.nio.charset.Charset;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Finds the SonarQube analyses of freestyle, Maven and multi-configuration builds while their log is written, on the
 * controller. The log passes through unchanged. Pipeline builds are read when they complete instead
 * ({@link SonarRunListener}): a filter of their log would run on the agent, without the build.
 */
@Extension
public final class SonarLogFilter extends ConsoleLogFilter implements Serializable {
    private static final long serialVersionUID = 1L;
    private static final Logger LOGGER = Logger.getLogger(SonarLogFilter.class.getName());

    @Override
    public OutputStream decorateLogger(Run build, OutputStream logger) {
        if (!(build instanceof AbstractBuild<?, ?> run) || !BouteillerConfiguration.get().isSonarEnabled()) {
            return logger;
        }
        return new Scanning(logger, run, run.getCharset());
    }

    private static final class Scanning extends LineTransformationOutputStream.Delegating {
        private final Run<?, ?> run;
        private final Charset charset;
        private final SonarLogScanner scanner = new SonarLogScanner();
        private int recorded;

        Scanning(OutputStream out, Run<?, ?> run, Charset charset) {
            super(out);
            this.run = run;
            this.charset = charset;
        }

        @Override
        protected void eol(byte[] bytes, int length) throws IOException {
            out.write(bytes, 0, length);
            try {
                if (scanner.line(trimEOL(new String(bytes, 0, length, charset)))) {
                    record(scanner.completed());
                }
            } catch (RuntimeException e) {
                // Finding analyses must never break the log of a build.
                LOGGER.log(Level.FINE, "Cannot read a line of " + run, e);
            }
        }

        @Override
        public void close() throws IOException {
            try {
                super.close();
            } finally {
                // The last analysis, even if its task line never came.
                record(scanner.finish());
            }
        }

        /** Records the analyses not recorded yet. */
        private void record(List<SonarAnalysis> analyses) {
            if (analyses.size() > recorded) {
                SonarAnalysesAction.record(run, analyses.subList(recorded, analyses.size()));
                recorded = analyses.size();
            }
        }
    }
}
