package com.aistock.research.shortterm;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public record LimitBoardContextSnapshot(
        LocalDate tradeDate,
        String source,
        String sourceUrl,
        Map<String, Context> up,
        Map<String, Context> down
) {
    public LimitBoardContextSnapshot {
        up = Map.copyOf(up);
        down = Map.copyOf(down);
    }

    public record Context(List<String> topics, String reason, String fullReason, String source, String sourceUrl,
                          String primaryTheme, String themeSource, String themeSourceUrl,
                          String reasonSource, String reasonSourceUrl) {
        public Context {
            topics = List.copyOf(topics);
        }

        public Context(List<String> topics, String reason, String fullReason, String source, String sourceUrl) {
            this(topics, reason, fullReason, source, sourceUrl, null, null, null,
                    reason == null ? null : source, reason == null ? null : sourceUrl);
        }
    }

    /** Some publishers store escaped line breaks even in HTML. Keep the source's headings and numbered paragraphs. */
    static String reasonText(String raw) {
        String body = raw.replace("\\r\\n", "\n").replace("\\n", "\n").lines().map(String::strip)
                .filter(line -> !line.isEmpty())
                .takeWhile(line -> !line.startsWith("（免责声明") && !line.startsWith("(免责声明") && !line.startsWith("免责声明"))
                .collect(Collectors.joining("\n"));
        return body.isEmpty() ? null : body;
    }
}
