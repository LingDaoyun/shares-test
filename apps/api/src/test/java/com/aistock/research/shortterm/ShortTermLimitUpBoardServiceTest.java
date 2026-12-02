package com.aistock.research.shortterm;

import com.aistock.research.integration.eastmoney.EastMoneyClient;
import com.aistock.research.integration.eastmoney.EastMoneyBrokenBoardPoolEntry;
import com.aistock.research.integration.eastmoney.EastMoneyIndexVolumeBar;
import com.aistock.research.integration.eastmoney.EastMoneyLimitDownPoolEntry;
import com.aistock.research.integration.eastmoney.EastMoneyLimitUpPoolEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicReference;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verifyNoInteractions;

class ShortTermLimitUpBoardServiceTest {

    private static final LocalDate TRADE_DATE = LocalDate.parse("2026-08-21");
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    @ParameterizedTest
    @CsvSource({
            "2026-12-01T23:29:00Z, 2026-12-01",
            "2026-12-02T01:25:00Z, 2026-12-02",
            "2026-11-29T02:00:00Z, 2026-11-27",
            "2026-10-06T02:00:00Z, 2026-09-30"
    })
    void metadataFailureStillReadsTheExpectedSessionAndValidatesEachPool(Instant now, LocalDate expected) {
        Clock clock = Clock.fixed(now, SHANGHAI);
        EastMoneyClient client = mock(EastMoneyClient.class);
        when(client.fetchLatestLimitPoolDate(LocalDate.now(clock))).thenThrow(new IllegalStateException("超时"));
        when(client.fetchLimitUpPool(expected)).thenReturn(List.of(entry("600001", "甲股", "半导体", 1, "09:30:00")));
        ShortTermLimitUpBoardSnapshot board = new ShortTermLimitUpBoardService(client, clock).snapshot(null);
        assertThat(board.tradeDate()).isEqualTo(expected);
        assertThat(board.available()).isTrue();
    }

    @Test
    void newlyPublishedSessionReplacesTheEarlierUnavailableSnapshotForThatDay() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-02T01:25:00Z"), SHANGHAI);
        LocalDate today = LocalDate.now(clock);
        EastMoneyClient client = mock(EastMoneyClient.class);
        when(client.fetchLimitUpPool(today)).thenThrow(new IllegalStateException("尚未发布"))
                .thenReturn(List.of(entry("600001", "甲股", "半导体", 1, "09:25:00")));
        when(client.fetchLatestLimitPoolDate(today)).thenReturn(today);
        ShortTermLimitUpBoardService service = new ShortTermLimitUpBoardService(client, clock);
        assertThat(service.snapshot(today).available()).isFalse();
        assertThat(service.snapshot(null).available()).isTrue();
        assertThat(service.cachedSnapshot(today).available()).isTrue();
    }

    @Test
    void contextCacheKeepsTheCompletedBoardForOneMinuteThenExpires() {
        var time = new AtomicReference<>(Instant.parse("2026-12-02T01:25:00Z"));
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(ignored -> time.get());
        EastMoneyClient client = mock(EastMoneyClient.class);
        when(client.fetchLimitUpPool(TRADE_DATE)).thenAnswer(ignored -> {
            time.updateAndGet(instant -> instant.plusSeconds(40));
            return List.of(entry("600001", "甲股", "半导体", 1, "09:25:00"));
        });
        ShortTermLimitUpBoardService service = new ShortTermLimitUpBoardService(client, clock);
        var board = service.snapshot(TRADE_DATE);
        time.updateAndGet(instant -> instant.plusSeconds(59));
        assertThat(service.cachedSnapshot(TRADE_DATE)).isSameAs(board);
        time.updateAndGet(instant -> instant.plusSeconds(1));
        assertThat(service.cachedSnapshot(TRADE_DATE)).isNull();
    }

    @Test
    void defaultBoardUsesLatestPublishedTradingDateAndCachesItForContext() {
        EastMoneyClient client = mock(EastMoneyClient.class);
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
        LocalDate published = today.minusDays(3);
        when(client.fetchLatestLimitPoolDate(today)).thenReturn(published);
        when(client.fetchLimitUpPool(published)).thenReturn(List.of(entry("600001", "甲股", "半导体", 1, "09:30:00")));
        ShortTermLimitUpBoardService service = new ShortTermLimitUpBoardService(client);

        ShortTermLimitUpBoardSnapshot snapshot = service.snapshot(null);
        assertThat(snapshot.tradeDate()).isEqualTo(published);
        assertThat(snapshot.available()).isTrue();
        assertThat(service.cachedSnapshot(today)).isNull();
        assertThat(service.cachedSnapshot(published)).isSameAs(snapshot);
        clearInvocations(client);
        assertThat(service.snapshot(null)).isSameAs(snapshot);
        assertThat(service.snapshot(published)).isSameAs(snapshot);
        verifyNoInteractions(client);
    }

    @Test
    void themeLookupOnlyReadsAnExistingSnapshotWithoutSourceRequests() {
        EastMoneyClient client = mock(EastMoneyClient.class);
        ShortTermLimitUpBoardService boardService = new ShortTermLimitUpBoardService(client);
        assertThat(boardService.cachedSnapshot(TRADE_DATE)).isNull();
        assertThat(boardService.cachedSnapshot(null)).isNull();
        verifyNoInteractions(client);
        when(client.fetchLimitUpPool(TRADE_DATE))
                .thenReturn(List.of(entry("600001", "甲股", "半导体", 1, "09:30:00")));
        ShortTermLimitUpBoardSnapshot snapshot = boardService.snapshot(TRADE_DATE);
        clearInvocations(client);
        assertThat(boardService.cachedSnapshot(TRADE_DATE)).isSameAs(snapshot);
        assertThat(boardService.cachedSnapshot(TRADE_DATE.minusDays(1))).isNull();
        verifyNoInteractions(client);
    }

    @Test
    void intradayCumulativeVolumeNeverComparesWithPreviousFullDay() {
        ShortTermMarketTurnover turnover = ShortTermLimitUpBoardService.marketTurnover(TRADE_DATE, List.of(), List.of(),
                new BigDecimal("100"), TRADE_DATE.atTime(10, 30));
        assertThat(turnover.volumeChangePercent()).isNull();
        assertThat(turnover.label()).isEqualTo("盘中暂不可比");
        assertThat(turnover.todayAmountYuan()).isEqualByComparingTo("100");
    }

    @Test
    void requestedHistoricalDateDoesNotBorrowFutureIndexBars() {
        List<EastMoneyIndexVolumeBar> bars = List.of(
                new EastMoneyIndexVolumeBar(TRADE_DATE.minusDays(2), new BigDecimal("100")),
                new EastMoneyIndexVolumeBar(TRADE_DATE.minusDays(1), new BigDecimal("110")),
                new EastMoneyIndexVolumeBar(TRADE_DATE, new BigDecimal("200")));
        ShortTermMarketTurnover turnover = ShortTermLimitUpBoardService.marketTurnover(TRADE_DATE.minusDays(1), bars, bars, null);
        assertThat(turnover.tradeDate()).isEqualTo(TRADE_DATE.minusDays(1));
        assertThat(turnover.volumeChangePercent()).isEqualByComparingTo("10");
    }
    private final ShortTermLimitUpBoardService service =
            new ShortTermLimitUpBoardService(mock(EastMoneyClient.class));

    @Test
    void brokenBoardFailureKeepsRatioUnknownAndCannotClaimWarmOrStrongSentiment() {
        EastMoneyClient client = mock(EastMoneyClient.class);
        List<EastMoneyLimitUpPoolEntry> earlySeals = IntStream.range(0, 60)
                .mapToObj(index -> entry("600" + String.format("%03d", index), "股" + index,
                        "半导体", 1, "09:30:00")).toList();
        when(client.fetchLimitUpPool(TRADE_DATE)).thenReturn(earlySeals);
        when(client.fetchBrokenBoardPool(TRADE_DATE)).thenThrow(new IllegalStateException("炸板池超时"));

        ShortTermLimitUpBoardSnapshot snapshot = new ShortTermLimitUpBoardService(client).snapshot(TRADE_DATE);

        assertThat(snapshot.available()).isTrue();
        assertThat(snapshot.brokenBoardAvailable()).isFalse();
        assertThat(snapshot.brokenStocks()).isEmpty();
        assertThat(snapshot.sentiment().brokenCount()).isNull();
        assertThat(snapshot.sentiment().sealBreakRatioPercent()).isNull();
        assertThat(snapshot.sentiment().tone()).isEqualTo("情绪待确认");
        assertThat(snapshot.sentiment().explanation()).contains("炸板率缺失").doesNotContain("炸板 0 家");
    }

    @Test
    void aConfirmedEmptyBrokenPoolRetainsTheRealZeroAndStrongTone() {
        List<EastMoneyLimitUpPoolEntry> earlySeals = IntStream.range(0, 60)
                .mapToObj(index -> entry("600" + String.format("%03d", index), "股" + index,
                        "半导体", 1, "09:30:00")).toList();

        ShortTermLimitUpBoardSnapshot snapshot = service.buildSnapshot(TRADE_DATE, Instant.now(),
                earlySeals, List.of(), List.of(), null, List.of());

        assertThat(snapshot.sentiment().brokenCount()).isZero();
        assertThat(snapshot.sentiment().sealBreakRatioPercent()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(snapshot.sentiment().tone()).isEqualTo("情绪强势");
        assertThat(snapshot.limitDownAvailable()).isTrue();
        assertThat(snapshot.limitDownStocks()).isEmpty();
    }

    @Test
    void aMissingBrokenPoolReturnIsMarkedUnavailable() {
        EastMoneyClient client = mock(EastMoneyClient.class);
        when(client.fetchLimitUpPool(TRADE_DATE))
                .thenReturn(List.of(entry("600001", "甲股", "半导体", 1, "09:30:00")));
        when(client.fetchBrokenBoardPool(TRADE_DATE)).thenReturn(null);

        ShortTermLimitUpBoardSnapshot snapshot = new ShortTermLimitUpBoardService(client).snapshot(TRADE_DATE);

        assertThat(snapshot.brokenBoardAvailable()).isFalse();
        assertThat(snapshot.sentiment().brokenCount()).isNull();
        assertThat(snapshot.dataGaps()).anyMatch(gap -> gap.contains("炸板率缺失"));
    }

    @Test
    void limitDownPoolFailureKeepsTheCountUnknownInsteadOfZero() {
        EastMoneyClient client = mock(EastMoneyClient.class);
        when(client.fetchLimitUpPool(TRADE_DATE))
                .thenReturn(List.of(entry("600001", "甲股", "半导体", 1, "09:25:00")));
        when(client.fetchLimitDownPool(TRADE_DATE)).thenThrow(new IllegalStateException("跌停池超时"));

        ShortTermLimitUpBoardSnapshot snapshot = new ShortTermLimitUpBoardService(client).snapshot(TRADE_DATE);

        assertThat(snapshot.available()).isTrue();
        assertThat(snapshot.limitDownAvailable()).isFalse();
        assertThat(snapshot.limitDownStocks()).isEmpty();
        assertThat(snapshot.sentiment().limitDownCount()).isNull();
        assertThat(snapshot.sentiment().explanation()).doesNotContain("跌停 0 家");
        assertThat(snapshot.dataGaps()).anyMatch(gap -> gap.contains("跌停家数缺失"));
    }

    @Test
    void exposesTheDescendingLimitDownLadderEvenWhenTheUpPoolFails() {
        EastMoneyClient client = mock(EastMoneyClient.class);
        when(client.fetchLimitUpPool(TRADE_DATE)).thenThrow(new IllegalStateException("涨停池超时"));
        when(client.fetchLimitDownPool(TRADE_DATE)).thenReturn(List.of(
                new EastMoneyLimitDownPoolEntry("000001", "首跌", "银行", null, null, null, null, null, 0, 1),
                new EastMoneyLimitDownPoolEntry("000002", "高度缺失", null, null, null, null, null, null, 0, null),
                new EastMoneyLimitDownPoolEntry("000003", "最高板", "医药", null, null, null, null, LocalTime.of(9, 30), 0, 4)
        ));

        ShortTermLimitUpBoardSnapshot snapshot = new ShortTermLimitUpBoardService(client).snapshot(TRADE_DATE);

        assertThat(snapshot.available()).isFalse();
        assertThat(snapshot.unavailableReason()).contains("涨停池超时");
        assertThat(snapshot.sentiment()).isNull();
        assertThat(snapshot.limitDownAvailable()).isTrue();
        assertThat(snapshot.limitDownStocks()).containsExactly(
                new ShortTermLimitDownStock("000003", "最高板", "医药", 4, LocalTime.of(9, 30)),
                new ShortTermLimitDownStock("000001", "首跌", "银行", 1, null),
                new ShortTermLimitDownStock("000002", "高度缺失", null, null, null)
        );
    }

    @Test
    void industryStatsGroupCountBoardDepthAndLeaders() {
        List<ShortTermLimitUpIndustryStat> stats = ShortTermLimitUpBoardService.industryStats(List.of(
                entry("600001", "甲股", "半导体", 1, "09:25:00"),
                entry("600002", "乙股", "半导体", 3, "10:10:00"),
                entry("600003", "丙股", "半导体", 2, "09:35:00"),
                entry("600004", "丁股", "医药", 1, "13:30:00")
        ));

        assertThat(stats).hasSize(2);
        ShortTermLimitUpIndustryStat semiconductor = stats.get(0);
        assertThat(semiconductor.industry()).isEqualTo("半导体");
        assertThat(semiconductor.limitUpCount()).isEqualTo(3);
        assertThat(semiconductor.maxConsecutiveBoards()).isEqualTo(3);
        assertThat(semiconductor.leaders()).containsExactly("乙股", "丙股", "甲股");
        assertThat(stats.get(1).industry()).isEqualTo("医药");
        assertThat(stats.get(1).limitUpCount()).isEqualTo(1);
    }

    @Test
    void sentimentComputesBreakRatioTimeBucketsAndCounts() {
        ShortTermLimitUpSentiment sentiment = ShortTermLimitUpBoardService.sentiment(List.of(
                entry("600001", "甲", "半导体", 1, "09:25:00"),
                entry("600002", "乙", "半导体", 2, "09:59:59"),
                entry("600003", "丙", "半导体", 1, "10:00:00"),
                entry("600004", "丁", "医药", 4, "11:29:59"),
                entry("600005", "戊", "医药", 1, "11:30:00"),
                entry("600006", "己", "医药", 1, "14:29:59"),
                entry("600007", "庚", "医药", 1, "14:30:00")
        ), 3, 2);

        assertThat(sentiment.limitUpCount()).isEqualTo(7);
        assertThat(sentiment.brokenCount()).isEqualTo(3);
        assertThat(sentiment.limitDownCount()).isEqualTo(2);
        assertThat(sentiment.sealBreakRatioPercent()).isEqualByComparingTo(new BigDecimal("30.00"));
        assertThat(sentiment.maxConsecutiveBoards()).isEqualTo(4);
        assertThat(sentiment.boards2PlusCount()).isEqualTo(2);
        assertThat(sentiment.boards3PlusCount()).isEqualTo(1);
        assertThat(sentiment.sealedBeforeTenCount()).isEqualTo(2);
        assertThat(sentiment.sealedMorningCount()).isEqualTo(2);
        assertThat(sentiment.sealedAfternoonCount()).isEqualTo(2);
        assertThat(sentiment.sealedTailCount()).isEqualTo(1);
        assertThat(sentiment.earlySealSharePercent()).isEqualByComparingTo(new BigDecimal("28.57"));
        assertThat(sentiment.tone()).isEqualTo("情绪冰点");
        assertThat(sentiment.explanation()).contains("炸板率 30.00%").contains("最高 4 连板");
    }

    @Test
    void tonePhasesFollowSealBreakRatioAndEarlySealShare() {
        List<EastMoneyLimitUpPoolEntry> sixtyEarly = IntStream.range(0, 60)
                .mapToObj(index -> entry(
                        "60" + String.format("%03d", index),
                        "股" + index,
                        "半导体",
                        1,
                        index < 35 ? "09:30:00" : "10:30:00"
                ))
                .toList();
        assertThat(ShortTermLimitUpBoardService.sentiment(sixtyEarly, 6, 2).tone()).isEqualTo("情绪强势");
        assertThat(ShortTermLimitUpBoardService.sentiment(sixtyEarly, 40, 2).tone()).isEqualTo("接力退潮");

        List<EastMoneyLimitUpPoolEntry> sixtyLateSeal = IntStream.range(0, 60)
                .mapToObj(index -> entry(
                        "60" + String.format("%03d", index),
                        "股" + index,
                        "半导体",
                        1,
                        index < 29 ? "09:30:00" : "10:30:00"
                ))
                .toList();
        assertThat(ShortTermLimitUpBoardService.sentiment(sixtyLateSeal, 6, 2).tone()).isEqualTo("情绪偏暖");

        List<EastMoneyLimitUpPoolEntry> mixed = IntStream.range(0, 30)
                .mapToObj(index -> entry(
                        "60" + String.format("%03d", index),
                        "股" + index,
                        "半导体",
                        1,
                        index < 29 ? "09:30:00" : "10:30:00"
                ))
                .toList();
        assertThat(ShortTermLimitUpBoardService.sentiment(mixed, 6, 2).tone()).isEqualTo("中性震荡");
    }

    @Test
    void buildSnapshotOrdersStocksByBoardDepthThenEarliestSealTime() {
        ShortTermLimitUpBoardSnapshot snapshot = service.buildSnapshot(
                TRADE_DATE,
                Instant.parse("2026-08-21T08:00:00Z"),
                List.of(
                        entry("600001", "甲", "半导体", 1, "09:25:00"),
                        entry("600002", "乙", "半导体", 3, "10:10:00"),
                        entry("600003", "丙", "半导体", 2, "09:30:00"),
                        entry("600004", "丁", "医药", 2, "09:26:00")
                ),
                List.of(new EastMoneyBrokenBoardPoolEntry(
                        "600099",
                        "测试炸板",
                        "半导体",
                        new BigDecimal("9.85"),
                        new BigDecimal("10.00"),
                        new BigDecimal("8.24"),
                        new BigDecimal("88000000"),
                        LocalTime.parse("10:05:00"),
                        2
                )),
                List.of(),
                null,
                List.of()
        );

        assertThat(snapshot.available()).isTrue();
        assertThat(snapshot.stocks()).extracting(ShortTermLimitUpStock::symbol)
                .containsExactly("600002", "600004", "600003", "600001");
        assertThat(snapshot.sentiment().maxConsecutiveBoards()).isEqualTo(3);
        assertThat(snapshot.sentiment().limitUpCount()).isEqualTo(4);
        assertThat(snapshot.brokenBoardAvailable()).isTrue();
        assertThat(snapshot.brokenStocks()).singleElement().satisfies(stock -> {
            assertThat(stock.symbol()).isEqualTo("600099");
            assertThat(stock.currentlySealed()).isFalse();
            assertThat(stock.sealBreakCount()).isEqualTo(2);
        });
        assertThat(snapshot.dataGaps()).isEmpty();
    }

    @Test
    void marketTurnoverComparesAlignedIndexVolumesAndLabelsPhases() {
        List<EastMoneyIndexVolumeBar> shanghaiBars = List.of(
                new EastMoneyIndexVolumeBar(LocalDate.parse("2026-08-20"), new BigDecimal("506633954")),
                new EastMoneyIndexVolumeBar(LocalDate.parse("2026-08-21"), new BigDecimal("446895868"))
        );
        List<EastMoneyIndexVolumeBar> shenzhenBars = List.of(
                new EastMoneyIndexVolumeBar(LocalDate.parse("2026-08-20"), new BigDecimal("596570236")),
                new EastMoneyIndexVolumeBar(LocalDate.parse("2026-08-21"), new BigDecimal("543953914"))
        );

        ShortTermMarketTurnover turnover = ShortTermLimitUpBoardService.marketTurnover(
                TRADE_DATE, shanghaiBars, shenzhenBars, new BigDecimal("1879264405345"));

        assertThat(turnover.tradeDate()).isEqualTo(LocalDate.parse("2026-08-21"));
        assertThat(turnover.todayVolumeHands()).isEqualByComparingTo(new BigDecimal("990849782"));
        assertThat(turnover.previousVolumeHands()).isEqualByComparingTo(new BigDecimal("1103204190"));
        // (990849782 - 1103204190) / 1103204190 ≈ -10.18%
        assertThat(turnover.volumeChangePercent()).isEqualByComparingTo(new BigDecimal("-10.18"));
        assertThat(turnover.label()).isEqualTo("显著缩量");
        assertThat(turnover.todayAmountYuan()).isEqualByComparingTo(new BigDecimal("1879264405345"));
        assertThat(turnover.explanation())
                .contains("显著缩量")
                .contains("18793 亿")
                .contains("-10.18%");
    }

    @Test
    void marketTurnoverAlignsToTheEarlierIndexDate() {
        List<EastMoneyIndexVolumeBar> shanghaiBars = List.of(
                new EastMoneyIndexVolumeBar(LocalDate.parse("2026-08-19"), new BigDecimal("100")),
                new EastMoneyIndexVolumeBar(LocalDate.parse("2026-08-20"), new BigDecimal("100")),
                new EastMoneyIndexVolumeBar(LocalDate.parse("2026-08-21"), new BigDecimal("120"))
        );
        // 深综指数缺 08-21：对齐到 08-20，前一日取两侧 08-19
        List<EastMoneyIndexVolumeBar> shenzhenBars = List.of(
                new EastMoneyIndexVolumeBar(LocalDate.parse("2026-08-19"), new BigDecimal("100")),
                new EastMoneyIndexVolumeBar(LocalDate.parse("2026-08-20"), new BigDecimal("200"))
        );

        ShortTermMarketTurnover turnover = ShortTermLimitUpBoardService.marketTurnover(
                TRADE_DATE, shanghaiBars, shenzhenBars, null);

        assertThat(turnover.tradeDate()).isEqualTo(LocalDate.parse("2026-08-20"));
        assertThat(turnover.todayVolumeHands()).isEqualByComparingTo(new BigDecimal("300"));
        assertThat(turnover.previousVolumeHands()).isEqualByComparingTo(new BigDecimal("200"));
        assertThat(turnover.volumeChangePercent()).isEqualByComparingTo(new BigDecimal("50.00"));
        assertThat(turnover.label()).isEqualTo("显著增量");
        assertThat(turnover.todayAmountYuan()).isNull();
        assertThat(turnover.explanation()).doesNotContain("成交额约");
    }

    @Test
    void marketTurnoverRejectsIncompleteIndexHistoryInsteadOfComparingAgainstZero() {
        List<EastMoneyIndexVolumeBar> shanghaiBars = List.of(
                new EastMoneyIndexVolumeBar(LocalDate.parse("2026-08-20"), new BigDecimal("100")),
                new EastMoneyIndexVolumeBar(LocalDate.parse("2026-08-21"), new BigDecimal("120"))
        );
        // 深综只有 08-20 一根，对齐日 08-20 缺前一日
        List<EastMoneyIndexVolumeBar> shenzhenBars = List.of(
                new EastMoneyIndexVolumeBar(LocalDate.parse("2026-08-20"), new BigDecimal("200"))
        );

        assertThatThrownBy(() -> ShortTermLimitUpBoardService.marketTurnover(
                TRADE_DATE, shanghaiBars, shenzhenBars, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("量能数据不完整");
    }

    @Test
    void turnoverLabelCoversAllPhases() {
        assertThat(ShortTermLimitUpBoardService.turnoverLabel(new BigDecimal("12"))).isEqualTo("显著增量");
        assertThat(ShortTermLimitUpBoardService.turnoverLabel(new BigDecimal("5"))).isEqualTo("温和增量");
        assertThat(ShortTermLimitUpBoardService.turnoverLabel(new BigDecimal("1"))).isEqualTo("平量");
        assertThat(ShortTermLimitUpBoardService.turnoverLabel(new BigDecimal("-5"))).isEqualTo("温和缩量");
        assertThat(ShortTermLimitUpBoardService.turnoverLabel(new BigDecimal("-15"))).isEqualTo("显著缩量");
    }

    private EastMoneyLimitUpPoolEntry entry(
            String symbol, String name, String industry, int boards, String firstSealTime
    ) {
        return new EastMoneyLimitUpPoolEntry(
                symbol,
                name,
                industry,
                new BigDecimal("7.11"),
                new BigDecimal("10.00"),
                new BigDecimal("100000000"),
                new BigDecimal("5.00"),
                new BigDecimal("2000000000"),
                boards,
                1,
                1,
                new BigDecimal("50000000"),
                LocalTime.parse(firstSealTime),
                LocalTime.parse(firstSealTime),
                0
        );
    }
}
