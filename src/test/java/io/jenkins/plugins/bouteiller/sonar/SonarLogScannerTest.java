package io.jenkins.plugins.bouteiller.sonar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The end-of-analysis lines of the scanners, as they print them. */
class SonarLogScannerTest {
    private static List<SonarAnalysis> scan(String... lines) {
        SonarLogScanner scanner = new SonarLogScanner();
        for (String line : lines) {
            scanner.line(line);
        }
        return scanner.finish();
    }

    @Test
    void scannerCli() {
        // SonarScanner CLI 8.4 against SonarQube Cloud: time and level before the message.
        assertEquals(List.of(new SonarAnalysis("https://sonarcloud.io", "demo_checkout-service", null, null,
                        "AaIOpWwvQqbkbPVpiE_J")),
                scan("17:40:51.961 INFO  ANALYSIS SUCCESSFUL, you can find the results at: "
                                + "https://sonarcloud.io/dashboard?id=demo_checkout-service",
                        "17:40:51.962 INFO  Note that you will be able to access the updated dashboard once the server "
                                + "has processed the submitted analysis report",
                        "17:40:51.962 INFO  More about the report processing at "
                                + "https://sonarcloud.io/api/ce/task?id=AaIOpWwvQqbkbPVpiE_J",
                        "17:40:53.095 INFO  EXECUTION SUCCESS"));
    }

    @Test
    void mavenScanner() {
        // sonar-maven-plugin 5.9: Maven prefix, key with a colon encoded in the address.
        assertEquals(List.of(new SonarAnalysis("https://sonar.example.com", "com.example:engine", null, null,
                        "8a0f0634-67b3-43e5-ac7a-96e55bb3328c")),
                scan("[INFO] --- sonar:5.9.0.7382:sonar (default-cli) @ engine ---",
                        "[INFO] ANALYSIS SUCCESSFUL, you can find the results at: "
                                + "https://sonar.example.com/dashboard?id=com.example%3Aengine",
                        "[INFO] Note that you will be able to access the updated dashboard once the server has "
                                + "processed the submitted analysis report",
                        "[INFO] More about the report processing at "
                                + "https://sonar.example.com/api/ce/task?id=8a0f0634-67b3-43e5-ac7a-96e55bb3328c",
                        "[INFO] BUILD SUCCESS"));
    }

    @Test
    void otherPrefixes() {
        // Gradle prints the message alone, the .NET scanner after "INFO: ".
        assertEquals(List.of(new SonarAnalysis("https://sonar.example.com", "app", null, null, "T1"),
                        new SonarAnalysis("https://sonar.example.com", "lib", null, null, "T2")),
                scan("ANALYSIS SUCCESSFUL, you can find the results at: https://sonar.example.com/dashboard?id=app",
                        "More about the report processing at https://sonar.example.com/api/ce/task?id=T1",
                        "INFO: ANALYSIS SUCCESSFUL, you can find the results at: "
                                + "https://sonar.example.com/dashboard?id=lib",
                        "INFO: More about the report processing at https://sonar.example.com/api/ce/task?id=T2"));
    }

    @Test
    void branchesPullRequestsAndContextPath() {
        assertEquals(List.of(new SonarAnalysis("https://ci.example.com/sonar", "app", "feature/login", null, "T1"),
                        new SonarAnalysis("https://ci.example.com/sonar", "app", null, "42", "T2")),
                scan("ANALYSIS SUCCESSFUL, you can find the results at: "
                                + "https://ci.example.com/sonar/dashboard?id=app&branch=feature%2Flogin",
                        "More about the report processing at https://ci.example.com/sonar/api/ce/task?id=T1",
                        "ANALYSIS SUCCESSFUL, you can find the results at: "
                                + "https://ci.example.com/sonar/dashboard?id=app&pullRequest=42",
                        "More about the report processing at https://ci.example.com/sonar/api/ce/task?id=T2"));
    }

    @Test
    void colorsAndConsoleNotes() {
        // Colors of the scanner, and a hidden Jenkins annotation before the line.
        assertEquals(List.of(new SonarAnalysis("https://sonar.example.com", "app", null, null, "T1")),
                scan("\u001B[8mha:////4Lz8AAAA\u001B[0m\u001B[1;34mINFO\u001B[0m ANALYSIS SUCCESSFUL, you can find "
                                + "the results at: https://sonar.example.com/dashboard?id=app\u001B[0m",
                        "\u001B[1;34mINFO\u001B[0m More about the report processing at "
                                + "https://sonar.example.com/api/ce/task?id=T1\r"));
    }

    @Test
    void quotedLines() {
        // The trace of sh shows the command before its output.
        assertEquals(List.of(new SonarAnalysis("https://sonar.example.com", "app", null, null, "T1")),
                scan("+ echo 'ANALYSIS SUCCESSFUL, you can find the results at: "
                                + "https://sonar.example.com/dashboard?id=app'",
                        "ANALYSIS SUCCESSFUL, you can find the results at: https://sonar.example.com/dashboard?id=app",
                        "+ echo \"More about the report processing at https://sonar.example.com/api/ce/task?id=T1\"",
                        "More about the report processing at https://sonar.example.com/api/ce/task?id=T1."));
    }

    @Test
    void analysisWithoutTaskLine() {
        SonarLogScanner scanner = new SonarLogScanner();
        assertTrue(scanner.line(
                "ANALYSIS SUCCESSFUL, you can find the results at: https://sonar.example.com/dashboard?id=app"));
        // Still waiting for its task line.
        assertEquals(List.of(), scanner.completed());
        assertFalse(scanner.line("BUILD SUCCESS"));
        assertEquals(List.of(new SonarAnalysis("https://sonar.example.com", "app", null, null, null)),
                scanner.finish());
    }

    @Test
    void taskOfAnotherServerIsIgnored() {
        assertEquals(List.of(new SonarAnalysis("https://sonar.example.com", "app", null, null, null)),
                scan("ANALYSIS SUCCESSFUL, you can find the results at: https://sonar.example.com/dashboard?id=app",
                        "More about the report processing at https://other.example.com/api/ce/task?id=T1"));
    }

    @Test
    void otherLinesAndAddresses() {
        assertEquals(List.of(),
                scan("[INFO] BUILD SUCCESS",
                        "ANALYSIS SUCCESSFUL, you can find the results at: https://sonar.example.com/project?id=app",
                        "ANALYSIS SUCCESSFUL, you can find the results at: file:/tmp/dashboard?id=app",
                        "ANALYSIS SUCCESSFUL, you can find the results at: https://sonar.example.com/dashboard",
                        "More about the report processing at https://sonar.example.com/api/ce/task?id=T1"));
    }
}
