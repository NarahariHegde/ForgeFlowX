package io.forgeflow.platform.kafka;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Naming rule: {@code forgeflow.a.b.v1} is dead-lettered to {@code forgeflow.a.b.dlq.v1}. */
public final class DeadLetterTopics {

    private static final Pattern VERSIONED = Pattern.compile("^(.*)\\.(v\\d+)$");

    private DeadLetterTopics() {
    }

    public static String forTopic(String topic) {
        Matcher m = VERSIONED.matcher(topic);
        return m.matches() ? m.group(1) + ".dlq." + m.group(2) : topic + ".dlq";
    }
}
