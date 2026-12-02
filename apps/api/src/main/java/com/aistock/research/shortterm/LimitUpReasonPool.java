package com.aistock.research.shortterm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** 同花顺每日涨停池。reason_type 为按源顺序排列的复盘关键词。 */
final class LimitUpReasonPool {
    static final String SOURCE = "同花顺涨停池";
    private static final String ENDPOINT = "https://data.10jqka.com.cn/dataapi/limit_up/limit_up_pool";
    private final ObjectMapper mapper;

    LimitUpReasonPool(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    record Row(List<String> topics, String url) {}
    record Page(int pages, Map<String, Row> rows) {}

    Map<String, Row> fetch(LocalDate date, Set<String> symbols) {
        Map<String, Row> rows = new HashMap<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        for (int page = 1; !rows.keySet().containsAll(symbols); page++) {
            long seconds = TimeUnit.NANOSECONDS.toSeconds(deadline - System.nanoTime());
            if (seconds < 1) break;
            try {
                var process = new ProcessBuilder("curl", "-fsS", "--compressed", "-A", "Mozilla/5.0",
                        "-e", "https://data.10jqka.com.cn/", "--connect-timeout", "3",
                        "--max-time", Long.toString(seconds), url(date, page))
                        .redirectError(ProcessBuilder.Redirect.DISCARD).start();
                try (var input = process.getInputStream()) {
                    var result = readPage(mapper.readTree(input), date, page, symbols);
                    if (result.isEmpty()) break;
                    rows.putAll(result.get().rows());
                    if (page >= result.get().pages()) break;
                } finally {
                    process.destroy();
                }
            } catch (IOException failure) {
                break;
            }
        }
        return rows;
    }

    Optional<Page> readPage(JsonNode root, LocalDate date, int page, Set<String> symbols) {
        if (root == null || root.path("status_code").asInt(-1) != 0) return Optional.empty();
        var data = root.path("data");
        var paging = data.path("page");
        if (!date.format(DateTimeFormatter.BASIC_ISO_DATE).equals(data.path("date").asText())
                || paging.path("page").asInt() != page || !data.path("info").isArray()) return Optional.empty();
        Map<String, Row> rows = new HashMap<>();
        String pageUrl = url(date, page);
        for (var item : data.path("info")) {
            String code = item.path("code").asText();
            if (!symbols.contains(code) || !item.path("reason_type").isTextual()) continue;
            List<String> topics = Arrays.stream(item.get("reason_type").asText().split("[+＋]"))
                    .map(String::strip).filter(s -> !s.isEmpty() && !s.equals("-") && !s.equals("--"))
                    .distinct().toList();
            if (!topics.isEmpty()) rows.put(code, new Row(topics, pageUrl));
        }
        return Optional.of(new Page(paging.path("count").asInt(1), rows));
    }

    private static String url(LocalDate date, int page) {
        return ENDPOINT + "?page=" + page + "&limit=200&field=199112,10,9001,330323,330324"
                + "&filter=HS,GEM2STAR&order_field=330324&order_type=0&date=" + date.format(DateTimeFormatter.BASIC_ISO_DATE);
    }
}
