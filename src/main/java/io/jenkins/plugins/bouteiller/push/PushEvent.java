package io.jenkins.plugins.bouteiller.push;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import io.jenkins.plugins.bouteiller.EventType;
import io.jenkins.plugins.bouteiller.util.Json;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * An event as the app reads it once decrypted, without the {@code serverId} of the registration, added
 * per device by {@link #toJson(String)}.
 *
 * @param jobFullName        full name of the job, {@code /} between folders
 * @param result             result of a completed build as Jenkins names it ({@code SUCCESS}, {@code FAILURE}…)
 * @param inputHasParameters whether the pending input asks for parameters
 * @param culprit            author of the last commit, or the user who started the build
 * @param occurredAt         when the plugin saw the event, in milliseconds since 1970
 */
public record PushEvent(
        String id,
        String jobFullName,
        String jobDisplayName,
        int buildNumber,
        EventType type,
        @CheckForNull String result,
        @CheckForNull String failedStage,
        @CheckForNull String inputId,
        @CheckForNull String inputMessage,
        @CheckForNull Boolean inputHasParameters,
        @CheckForNull String culprit,
        @CheckForNull String buildUrl,
        long occurredAt) {

    /** Version of the format, read by the app before the other fields. */
    public static final int FORMAT_VERSION = 1;

    /** Bound of the input message, the longest free text, to stay within the 4 KB of APNs. */
    static final int INPUT_MESSAGE_MAX_BYTES = 1500;

    /**
     * Largest notification the relay forwards: the 4096 bytes of an APNs alert ({@code RelayService.APNS_PAYLOAD_LIMIT}),
     * which also bound the {@code payload} field of {@code POST /v1/push}.
     */
    static final int RELAY_PAYLOAD_LIMIT = 4096;
    /**
     * Room kept for what the relay wraps around the encrypted event: {@code aps} with the fallback text, the sound,
     * {@code mutable-content} and the {@code thread-id} take about 130 bytes; the rest is margin.
     */
    static final int RELAY_ENVELOPE_BYTES = 256;
    /**
     * Largest event in JSON, UTF-8: once encrypted ({@link EventCipher#OVERHEAD}) and in base64 (4 characters for 3
     * bytes), it fills at most {@code RELAY_PAYLOAD_LIMIT - RELAY_ENVELOPE_BYTES} characters. A larger event would be
     * refused by the relay and lost.
     */
    static final int MAX_JSON_BYTES = (RELAY_PAYLOAD_LIMIT - RELAY_ENVELOPE_BYTES) / 4 * 3 - EventCipher.OVERHEAD;
    private static final String ELLIPSIS = "…";
    /** Number of texts {@link #shortened(int, int)} may cut. */
    private static final int SHORTENABLE_TEXTS = 4;

    public PushEvent {
        inputMessage = inputMessage == null ? null : truncateUtf8(inputMessage, INPUT_MESSAGE_MAX_BYTES);
    }

    /** An event with a new identifier, seen now. */
    public static PushEvent of(
            String jobFullName,
            String jobDisplayName,
            int buildNumber,
            EventType type,
            @CheckForNull String result,
            @CheckForNull String failedStage,
            @CheckForNull String inputId,
            @CheckForNull String inputMessage,
            @CheckForNull Boolean inputHasParameters,
            @CheckForNull String culprit,
            @CheckForNull String buildUrl) {
        return new PushEvent(
                UUID.randomUUID().toString(),
                jobFullName,
                jobDisplayName,
                buildNumber,
                type,
                result,
                failedStage,
                inputId,
                inputMessage,
                inputHasParameters,
                culprit,
                buildUrl,
                System.currentTimeMillis());
    }

    /**
     * The JSON encrypted for one device; absent values are left out. Within {@link #MAX_JSON_BYTES} once serialized:
     * the texts shown to the user are shortened when needed (escaping and long names can exceed it), the input
     * message first, then the culprit, the failed stage and the display name. The full name of the job and the URL of
     * the build, which identify the build in the app, are never cut.
     */
    public Map<String, Object> toJson(String serverId) {
        PushEvent event = this;
        Map<String, Object> json = event.json(serverId);
        int size = serializedSize(json);
        for (int text = 0; text < SHORTENABLE_TEXTS && size > MAX_JSON_BYTES; text++) {
            event = event.shortened(text, size - MAX_JSON_BYTES);
            json = event.json(serverId);
            size = serializedSize(json);
        }
        return json;
    }

    private Map<String, Object> json(String serverId) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("v", FORMAT_VERSION);
        json.put("id", id);
        json.put("serverId", serverId);
        json.put("jobFullName", jobFullName);
        json.put("jobDisplayName", jobDisplayName);
        json.put("buildNumber", buildNumber);
        json.put("eventType", type.wireName());
        putIfPresent(json, "result", result);
        putIfPresent(json, "failedStage", failedStage);
        putIfPresent(json, "inputId", inputId);
        putIfPresent(json, "inputMessage", inputMessage);
        if (inputHasParameters != null) {
            json.put("inputHasParameters", inputHasParameters);
        }
        putIfPresent(json, "culprit", culprit);
        putIfPresent(json, "buildUrl", buildUrl);
        json.put("occurredAt", occurredAt);
        return json;
    }

    private static int serializedSize(Map<String, Object> json) {
        return Json.write(json).getBytes(StandardCharsets.UTF_8).length;
    }

    /**
     * This event with one of its texts ({@code text}: 0 the input message, 1 the culprit, 2 the failed stage, 3 the
     * display name) shorter by at least {@code excess} bytes once serialized, or reduced to an ellipsis. Cutting
     * {@code excess} UTF-8 bytes is enough: an escaped character takes at least as many bytes in JSON as in UTF-8.
     */
    private PushEvent shortened(int text, int excess) {
        String message = inputMessage;
        String author = culprit;
        String stage = failedStage;
        String displayName = jobDisplayName;
        switch (text) {
            case 0 -> message = shorten(message, excess);
            case 1 -> author = shorten(author, excess);
            case 2 -> stage = shorten(stage, excess);
            default -> displayName = shorten(displayName, excess);
        }
        return new PushEvent(id, jobFullName, displayName, buildNumber, type, result, stage, inputId, message,
                inputHasParameters, author, buildUrl, occurredAt);
    }

    @CheckForNull
    private static String shorten(@CheckForNull String text, int excess) {
        if (text == null) {
            return null;
        }
        int length = text.getBytes(StandardCharsets.UTF_8).length;
        return truncateUtf8(text, Math.max(length - excess, ELLIPSIS.getBytes(StandardCharsets.UTF_8).length));
    }

    private static void putIfPresent(Map<String, Object> json, String key, @CheckForNull String value) {
        if (value != null) {
            json.put(key, value);
        }
    }

    /**
     * Grouping identifier of the notifications of a job ({@code thread-id} of APNs): a hash of the server and the job,
     * so that the relay and APNs do not see the job name.
     */
    public static String threadId(String serverId, String jobFullName) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((serverId + "\n" + jobFullName).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash).substring(0, 22);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** {@code text} cut to at most {@code maxBytes} UTF-8 bytes, ellipsis included, without splitting a character. */
    static String truncateUtf8(String text, int maxBytes) {
        if (text.getBytes(StandardCharsets.UTF_8).length <= maxBytes) {
            return text;
        }
        int budget = maxBytes - ELLIPSIS.getBytes(StandardCharsets.UTF_8).length;
        CharsetEncoder encoder = StandardCharsets.UTF_8
                .newEncoder()
                .onMalformedInput(CodingErrorAction.IGNORE)
                .onUnmappableCharacter(CodingErrorAction.IGNORE);
        ByteBuffer buffer = ByteBuffer.allocate(budget);
        CharBuffer input = CharBuffer.wrap(text);
        // The encoder stops before a character (or surrogate pair) that does not fit.
        encoder.encode(input, buffer, true);
        return text.substring(0, input.position()) + ELLIPSIS;
    }
}
