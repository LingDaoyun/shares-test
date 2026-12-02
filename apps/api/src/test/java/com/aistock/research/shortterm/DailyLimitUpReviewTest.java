package com.aistock.research.shortterm;

import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class DailyLimitUpReviewTest {
    private static final LocalDate DATE = LocalDate.of(2026, 11, 19);
    private static final String CARD = """
            <aside id="stock-SH-600156-detail">
              <div><strong>华升股份</strong><span>SH.600156</span><time datetime="2026-11-19">2026-11-19</time></div>
              <h3>概念题材</h3><p>国产算力</p><h3>涨停原因</h3>
              <section><h4>涨停客 · <time datetime="2026-11-19">2026-11-19</time></h4>
              <p>算力租赁</p><p>拟收购易信科技。</p></section>
            </aside>
            """;

    @Test
    void takesTheReviewedThemeAndCatalystOnlyForTheRequestedStockAndSession() {
        var result = DailyLimitUpReview.parse(Jsoup.parse(CARD + CARD.replace("600156", "600157"),
                "https://ttzhang.cn/code?date=2026-11-19"), DATE, Set.of("600156"));
        assertThat(result).containsOnlyKeys("600156");
        var entry = result.get("600156");
        assertThat(entry.theme()).isEqualTo("国产算力");
        assertThat(entry.reason()).contains("拟收购易信科技");
        assertThat(entry.url()).isEqualTo("https://ttzhang.cn/code?date=2026-11-19#stock-SH-600156");
    }

    @Test
    void fallsBackOnTransferFailureAndLinksToTheMirrorActuallyRead() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/failed", exchange -> {
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        server.createContext("/ok", exchange -> {
            byte[] body = CARD.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var stream = exchange.getResponseBody()) { stream.write(body); }
        });
        server.start();
        try {
            String root = "http://127.0.0.1:" + server.getAddress().getPort();
            var reader = new DailyLimitUpReview(List.of(root + "/failed?date=", root + "/ok?date="));
            var row = reader.fetch(DATE, Set.of("600156")).get("600156");
            assertThat(row.fullReason()).isEqualTo("拟收购易信科技。");
            assertThat(row.url()).isEqualTo(root + "/ok?date=2026-11-19#stock-SH-600156");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void retainsAllParagraphsFromTheSelectedBullishReviewAlongsideTheExistingExcerpt() {
        String longParagraph = "公司披露智算项目进展。".repeat(20);
        String body = "<p>" + longParagraph + "<br>二、业务布局。\\n三、交易条件。</p><p>四、审核进度。</p>";
        String html = CARD.replace("<p>拟收购易信科技。</p>", body)
                .replace("</aside>", "<h3>跌停原因</h3><section><h4>跌停客 · <time datetime=\"2026-11-19\">当天</time></h4>"
                        + "<p></p><p>相反方向</p></section></aside>");
        var entry = DailyLimitUpReview.parse(Jsoup.parse(html), DATE, Set.of("600156")).get("600156");
        assertThat(entry.reason()).isEqualTo(longParagraph.substring(0, 160) + "…");
        assertThat(entry.fullReason()).isEqualTo(longParagraph + "\n二、业务布局。\n三、交易条件。\n四、审核进度。");
        assertThat(DailyLimitUpReview.parse(Jsoup.parse(CARD.replace("涨停原因", "跌停原因")), DATE, Set.of("600156"))).isEmpty();
    }

    @Test
    void rejectsYesterdayReplaysAndMissingThemesInsteadOfUsingTheIndustryPrintedOnTheCard() {
        for (String html : new String[]{CARD.replace("2026-11-19", "2026-11-18"),
                CARD.replace("涨停客 · <time datetime=\"2026-11-19", "涨停客 · <time datetime=\"2026-11-18"),
                CARD.replace("国产算力", "暂无题材")}) {
            assertThat(DailyLimitUpReview.parse(Jsoup.parse(html), DATE, Set.of("600156"))).isEmpty();
        }
    }
}
