package io.jenkins.plugins.bouteiller.dependencytrack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The lines of the Jenkins Dependency-Track plugin 7.x, as seen on a real controller. */
class DependencyTrackLogScannerTest {
    private static final String UUID = "5d009e1b-16f7-444c-9128-aec1028097bb";

    private static DependencyTrackUpload scan(List<String> lines) {
        DependencyTrackLogScanner scanner = new DependencyTrackLogScanner();
        lines.forEach(scanner::line);
        return scanner.upload();
    }

    @Test
    void synchronousByName() {
        DependencyTrackUpload upload = scan(List.of(
                "[DependencyTrack] Reading artifact \"target/backend.cdx.json\"",
                "[DependencyTrack] Publishing artifact \"target/backend.cdx.json\" to Dependency-Track - https://dt-api.example.com/",
                "[DependencyTrack] The artifact was successfully published. You may now navigate to https://dt.example.com/projects/ to view the results.",
                "[DependencyTrack] Polling Dependency-Track for processing status",
                "[DependencyTrack] Looking up id of newly created project with name \"Portal backend\" and version \"stable\"",
                "[DependencyTrack] Processing vulnerabilities"));
        assertEquals("https://dt-api.example.com", upload.getApiUrl());
        assertEquals("https://dt.example.com", upload.getFrontendUrl());
        assertNull(upload.getProjectId());
        assertEquals("Portal backend", upload.getProjectName());
        assertEquals("stable", upload.getProjectVersion());
        assertTrue(upload.isSynchronous());
        assertTrue(upload.identifiesProject());
    }

    @Test
    void byUUID() {
        DependencyTrackUpload upload = scan(List.of(
                "[DependencyTrack] Publishing artifact \"frontend.cdx.json\" to Dependency-Track - https://dt.example.com",
                "[DependencyTrack] The artifact was successfully published. You may now navigate to https://dt.example.com/projects/" + UUID
                        + " to view the results."));
        assertEquals(UUID, upload.getProjectId());
        assertFalse(upload.isSynchronous(), "no lookup line: asynchronous");
        assertTrue(upload.identifiesProject());
    }

    /** Asynchronous by name: nothing tells the project, the app links it by hand. */
    @Test
    void asynchronousByNameIdentifiesNothing() {
        DependencyTrackUpload upload = scan(List.of(
                "[DependencyTrack] Publishing artifact \"frontend.cdx.json\" to Dependency-Track - https://dt.example.com",
                "[DependencyTrack] The artifact was successfully published. You may now navigate to https://dt.example.com/projects/ to view the results."));
        assertFalse(upload.identifiesProject());
    }

    @Test
    void german() {
        DependencyTrackUpload upload = scan(List.of(
                "[DependencyTrack] Hochladen von Artefakt \"bom.json\" in Dependency-Track - https://dt.example.com",
                "[DependencyTrack] Das Artefakt wurde erfolgreich hochgeladen. Sie können nun https://dt.example.com/projects/" + UUID
                        + " aufrufen, um die Ergebnisse anzusehen."));
        assertEquals("https://dt.example.com", upload.getApiUrl());
        assertEquals(UUID, upload.getProjectId());
    }

    @Test
    void colorsAndOtherLinesAreIgnored() {
        DependencyTrackUpload upload = scan(List.of(
                "\u001B[32m[DependencyTrack] Publishing artifact \"bom.json\" to Dependency-Track - https://dt.example.com\u001B[0m",
                "[INFO] see https://dt.example.com/projects/" + UUID,
                "\u001B[32m[DependencyTrack] The artifact was successfully published. You may now navigate to https://dt.example.com/projects/"
                        + UUID + " to view the results.\u001B[0m"));
        assertEquals(UUID, upload.getProjectId());
    }

    /** Versions 3 to 5.1 of the Dependency-Track plugin: no artifact name in the publishing line. */
    @Test
    void olderVersionsOfThePlugin() {
        DependencyTrackUpload upload = scan(List.of(
                "[DependencyTrack] Publishing artifact to Dependency-Track - https://dt.example.com",
                "[DependencyTrack] The artifact was successfully published. You may now navigate to https://dt.example.com/projects/ to view the results.",
                "[DependencyTrack] Looking up id of newly created project with name \"shop\" and version \"beta\""));
        assertEquals("https://dt.example.com", upload.getApiUrl());
        assertEquals("shop", upload.getProjectName());
        DependencyTrackUpload german = scan(List.of(
                "[DependencyTrack] Hochladen von Artefakt in Dependency-Track - https://dt.example.com",
                "[DependencyTrack] Das Artefakt wurde erfolgreich hochgeladen. Sie können nun https://dt.example.com/projects/" + UUID
                        + " aufrufen, um die Ergebnisse anzusehen."));
        assertEquals("https://dt.example.com", german.getApiUrl());
        assertEquals(UUID, german.getProjectId());
    }

    @Test
    void noUpload() {
        assertNull(scan(List.of("[INFO] BUILD SUCCESS", "[DependencyTrack] Publishing artifact \"bom.json\" to Dependency-Track - https://x")));
    }
}
