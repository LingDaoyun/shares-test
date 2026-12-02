package com.aistock.research.shortterm;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Reads the dated editorial theme in the detail panel. The shorter card label can be a fallback industry. */
@Component
public class DailyLimitUpReview {
    private static final Pattern STOCK_DETAIL = Pattern.compile("stock-(SH|SZ|BJ)-(\\d{6})-detail");
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private final List<String> endpoints;

    public DailyLimitUpReview() {
        this(List.of("https://ttzhang.cn/code?date=", "https://oka.bino.cc/code?date="));
    }

    DailyLimitUpReview(List<String> endpoints) {
        this.endpoints = List.copyOf(endpoints);
    }

    record Entry(String theme, String reason, String fullReason, String url) {}

    Map<String, Entry> fetch(LocalDate date, Set<String> symbols) {
        if (symbols.isEmpty()) return Map.of();
        for (String endpoint : endpoints) {
            try {
                Document page = download(endpoint + date);
                return parse(page, date, symbols);
            } catch (IOException unavailable) {
                // A transfer may time out partway through this large page. Try the publisher's other host.
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return Map.of();
    }

    private static Document download(String url) throws IOException, InterruptedException {
        Process process = null;
        try {
            process = new ProcessBuilder("curl", "-fsSL", "--compressed", "--connect-timeout", "3",
                    "--max-time", "16", "--max-filesize", String.valueOf(MAX_BYTES), url)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            byte[] html;
            try (var response = process.getInputStream()) {
                html = response.readNBytes(MAX_BYTES + 1);
            }
            if (html.length == 0 || html.length > MAX_BYTES || process.waitFor() != 0) {
                throw new IOException("Incomplete daily limit-up review");
            }
            return Jsoup.parse(new String(html, StandardCharsets.UTF_8), url);
        } finally {
            if (process != null) process.destroy();
        }
    }

    static Map<String, Entry> parse(Document document, LocalDate date, Set<String> symbols) {
        Map<String, Entry> result = new HashMap<>();
        String dated = "time[datetime=" + date + "]";
        for (Element card : document.select("aside[id^=stock-]")) {
            var id = STOCK_DETAIL.matcher(card.id());
            if (!id.matches() || !symbols.contains(id.group(2)) || card.selectFirst("div > " + dated) == null) continue;
            // The page also prints explanations from other dates/directions.
            Element heading = card.selectFirst("h3:matchesOwn(^涨停原因$)");
            if (heading == null) continue;
            var reviews = heading.nextElementSiblings().stream().takeWhile(el -> el.normalName().equals("section"))
                    .filter(section -> section.selectFirst("h4 > " + dated) != null).toList();
            if (reviews.isEmpty()) continue;
            Element concept = card.selectFirst("h3:matchesOwn(^概念题材$) + p");
            if (concept == null) continue;
            String theme = concept.text().split("[（(、]", 2)[0].strip();
            if (theme.isBlank() || Set.of("暂无题材", "暂无", "其他", "未分类", "无", "未知", "—", "-").contains(theme)) continue;

            Element review = reviews.stream().filter(section -> section.selectFirst("h4:contains(涨停客) + p + p:not(:empty)") != null)
                    .findFirst().orElse(reviews.get(0));
            var paragraphs = review.select("h4 + p ~ p:not(:empty)");
            if (paragraphs.isEmpty()) paragraphs = review.select("h4 + p:not(:empty)");
            String fullReason = LimitBoardContextSnapshot.reasonText(paragraphs.stream().map(Element::wholeText)
                    .collect(Collectors.joining("\n")));
            String reason = fullReason == null ? null : paragraphs.first().text().replace("\\n", " ").strip();
            if (reason != null && reason.length() > 160) reason = reason.substring(0, 160) + "…";
            String anchor = "stock-" + id.group(1) + "-" + id.group(2);
            result.putIfAbsent(id.group(2), new Entry(theme, reason, fullReason, document.location() + "#" + anchor));
        }
        return result;
    }
}
