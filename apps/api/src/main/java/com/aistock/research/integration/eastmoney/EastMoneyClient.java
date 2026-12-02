package com.aistock.research.integration.eastmoney;

import com.aistock.research.config.LiveDataProperties;
import com.aistock.research.history.KlineHistoryRecorder;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.client.RestClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.net.URI;
import java.net.URLEncoder;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

@Component
public class EastMoneyClient {

    private static final Logger logger = LoggerFactory.getLogger(EastMoneyClient.class);
    private static final Charset GB18030 = Charset.forName("GB18030");
    private static final String QUOTE_FIELDS = "f2,f3,f5,f6,f8,f9,f10,f12,f13,f14,f15,f16,f17,f20,f21,f23,f60,f100,f115,f124";
    private static final ZoneId CHINA_MARKET_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter TENCENT_QUOTE_TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final String FUND_FLOW_FIELDS = "f12,f13,f14,f62,f184,f66,f69,f72,f75,f78,f81,f84,f87,f124";
    private static final String GLOBAL_QUOTE_FIELDS = "f1,f2,f3,f4,f12,f13,f14,f18,f124,f152";
    private static final String FUND_FLOW_MINUTE_FIELDS = "f51,f52,f53,f54,f55,f56,f57";
    private static final String FUND_FLOW_DAY_FIELDS = "f51,f52,f53,f54,f55,f56,f57,f58,f59,f60,f61,f62,f63,f64,f65";
    private static final String EASTMONEY_FUND_FLOW_DAY_URL = "https://push2his.eastmoney.com/api/qt/stock/fflow/daykline/get";
    private static final String INDUSTRY_FUND_FLOW_FIELDS = "f62,f184,f66,f69,f72,f75,f104,f105,f124,f152";
    private static final String BOARD_STOCK_FUND_FLOW_FIELDS = "f12,f14,f2,f3,f62,f184,f66,f72,f124";
    private static final Pattern BOARD_CODE_PATTERN = Pattern.compile("BK\\d+");
    private static final String INDUSTRY_BOARD_FIELDS = "f12,f14";
    static final String A_SHARE_FILTER = "m:0+t:6,m:0+t:80,m:1+t:2,m:1+t:23,m:0+t:81+s:2048";
    private static final String INDUSTRY_BOARD_FILTER = "m:90 t:2 f:!50";
    private static final String INDUSTRY_FUND_FLOW_FILTER = "m:90+s:4";
    private static final int MAX_QUOTE_PAGE_SIZE = 100;
    private static final int SINA_QUOTE_PAGE_SIZE = 80;
    private static final String SINA_QUOTE_API = "https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/Market_Center.";
    private static final int SNAPSHOT_PAGE_ATTEMPTS = 2;
    private static final int EASTMONEY_ATTEMPTS = 1;
    private static final int EASTMONEY_REMOTE_ATTEMPTS = 3;
    private static final int GENERIC_REMOTE_ATTEMPTS = 2;
    private static final long EASTMONEY_MIN_INTERVAL_MILLIS = 650;
    private static final long TENCENT_HISTORY_MIN_INTERVAL_MILLIS = 200;
    private static final long SINA_HISTORY_MIN_INTERVAL_MILLIS = 200;
    private static final long HISTORY_SOURCE_COOLDOWN_MILLIS = TimeUnit.MINUTES.toMillis(5);
    private static final long TURNOVER_SUPPLEMENT_COOLDOWN_MILLIS = TimeUnit.MINUTES.toMillis(5);
    private static final List<String> EASTMONEY_PUSH2_HOSTS = List.of(
            "push2delay.eastmoney.com",
            "push2.eastmoney.com",
            "17.push2.eastmoney.com",
            "29.push2.eastmoney.com",
            "73.push2.eastmoney.com",
            "91.push2.eastmoney.com"
    );
    private static final long INDUSTRY_BOARD_CACHE_SECONDS = 3600;
    private static final long INDUSTRY_CONSTITUENT_CACHE_SECONDS = 300;
    private static final long BOARD_STOCK_FUND_FLOW_CACHE_SECONDS = 120;
    private static final String FINANCIAL_COLUMNS = String.join(",",
            "SECURITY_CODE",
            "SECURITY_NAME_ABBR",
            "REPORTDATE",
            "DATATYPE",
            "WEIGHTAVG_ROE",
            "MGJYXJJE",
            "XSMLL",
            "YSTZ",
            "SJLTZ",
            "BASIC_EPS",
            "BPS",
            "TOTAL_OPERATE_INCOME",
            "PARENT_NETPROFIT",
            "ASSIGNDSCRPT",
            "ZXGXL",
            "SECUCODE"
    );

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final LiveDataProperties properties;
    private final KlineHistoryRecorder klineHistoryRecorder;
    private final Object industryBoardCacheLock = new Object();
    private final ReentrantLock eastMoneyRequestLock = new ReentrantLock(true);
    private final Object tencentHistoryRequestLock = new Object();
    private final ReentrantLock sinaHistoryRequestLock = new ReentrantLock(true);
    private final Map<String, CachedQuotes> industryConstituentCache = new ConcurrentHashMap<>();
    private final Map<String, CachedBoardStockFundFlows> boardStockFundFlowCache = new ConcurrentHashMap<>();
    private volatile CachedIndustryBoards cachedIndustryBoards = new CachedIndustryBoards(List.of(), Instant.EPOCH);
    private volatile long lastEastMoneyRequestMillis;
    private volatile long lastTencentHistoryRequestMillis;
    private volatile long lastSinaHistoryRequestMillis;
    private volatile HistoryFailure tencentHistoryFailure;
    private volatile HistoryFailure eastMoneyHistoryFailure;
    private volatile long turnoverSupplementRetryAfterMillis;
    private final Map<String, CachedIndexMinutes> indexMinuteCache = new HashMap<>();

    public EastMoneyClient(RestClient restClient, ObjectMapper objectMapper, LiveDataProperties properties) {
        this(restClient, objectMapper, properties, null);
    }

    @Autowired
    public EastMoneyClient(
            RestClient restClient,
            ObjectMapper objectMapper,
            LiveDataProperties properties,
            KlineHistoryRecorder klineHistoryRecorder
    ) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.klineHistoryRecorder = klineHistoryRecorder;
    }

    public List<EastMoneyQuote> fetchLiquidAshareQuotes(int limit) {
        int safeLimit = Math.max(1, limit);
        int pageSize = Math.min(MAX_QUOTE_PAGE_SIZE, Math.max(50, safeLimit));
        RuntimeException[] failure = new RuntimeException[1];
        List<EastMoneyQuote> quotes = AshareQuotePaginator.collect(safeLimit, pageNumber -> {
            try {
                return fetchAshareQuotePage(pageNumber, pageSize);
            } catch (RuntimeException exception) {
                failure[0] = exception;
                return new AshareQuotePage(0, List.of());
            }
        });
        if (quotes.isEmpty() && failure[0] != null) {
            throw new IllegalStateException("东方财富行情数据获取失败", failure[0]);
        }
        return quotes;
    }

    public List<EastMoneyQuote> fetchAshareQuotes(int limit) {
        return fetchAshareQuoteSnapshot(limit).quotes();
    }

    public AshareQuoteSnapshot fetchAshareQuoteSnapshot(int limit) {
        ensureNotInterrupted();
        AshareQuoteSnapshot primary = null;
        RuntimeException primaryFailure = null;
        try {
            primary = fetchEastMoneyQuoteSnapshot(limit);
            if (fulfillsQuoteRequest(primary)) return primary;
            logger.warn("东方财富全市场行情覆盖不完整（{}/{}），尝试新浪证券清单和腾讯行情",
                    primary.fetchedCount(), primary.expectedCount());
        } catch (RuntimeException eastMoneyFailure) {
            if (eastMoneyFailure instanceof CancellationException cancelled) throw cancelled;
            ensureNotInterrupted();
            primaryFailure = eastMoneyFailure;
            logger.warn("东方财富全市场行情不可用，改用新浪证券清单和腾讯行情：{}", rootMessage(eastMoneyFailure));
        }
        try {
            AshareQuoteSnapshot backup = fetchTencentAshareQuoteSnapshot(limit);
            if (!backup.complete() && primary != null && primary.expectedCount() > 0 && backup.expectedCount() > 0
                    && primary.expectedCount() != backup.expectedCount()) {
                backup = new AshareQuoteSnapshot(backup.quotes(), backup.requestedCount(), backup.expectedCount(),
                        backup.fetchedCount(), backup.missingCount(), false,
                        backup.source() + "（东财" + primary.expectedCount() + "/新浪hs_a"
                                + backup.expectedCount() + "；范围差异未核实）", backup.fetchedAt());
            }
            if (fulfillsQuoteRequest(backup)) return backup;
            if (primary == null) {
                return quoteSnapshotWithSource(backup, backup.source() + "（主源获取失败；备用覆盖"
                        + backup.fetchedCount() + "/" + backup.expectedCount() + "，保留备用不完整快照）");
            }
            AshareQuoteSnapshot selected = betterCoveredQuoteSnapshot(primary, backup);
            return quoteSnapshotWithSource(selected, selected.source() + "（主源覆盖"
                    + primary.fetchedCount() + "/" + primary.expectedCount() + "；备用覆盖"
                    + backup.fetchedCount() + "/" + backup.expectedCount() + "；保留"
                    + (selected == primary ? "主源" : "备用") + "不完整快照）");
        } catch (RuntimeException backupFailure) {
            if (backupFailure instanceof CancellationException cancelled) throw cancelled;
            ensureNotInterrupted();
            if (primary != null) {
                return quoteSnapshotWithSource(primary, primary.source() + "（主源不完整，覆盖"
                        + primary.fetchedCount() + "/" + primary.expectedCount()
                        + "；备用获取失败：" + rootMessage(backupFailure) + "）");
            }
            if (primaryFailure != null) backupFailure.addSuppressed(primaryFailure);
            throw new IllegalStateException("A股全市场行情主备数据源均不可用：" + rootMessage(backupFailure), backupFailure);
        }
    }

    private boolean fulfillsQuoteRequest(AshareQuoteSnapshot snapshot) {
        return snapshot.expectedCount() > 0 && snapshot.fetchedCount() == snapshot.quotes().size()
                && snapshot.fetchedCount() >= Math.min(snapshot.requestedCount(), snapshot.expectedCount())
                && (snapshot.requestedCount() < snapshot.expectedCount() || snapshot.complete());
    }

    private AshareQuoteSnapshot betterCoveredQuoteSnapshot(AshareQuoteSnapshot primary, AshareQuoteSnapshot backup) {
        boolean primaryKnown = primary.expectedCount() > 0;
        boolean backupKnown = backup.expectedCount() > 0;
        if (primaryKnown != backupKnown) return primaryKnown ? primary : backup;
        if (primaryKnown) {
            long primaryCoverage = (long) primary.fetchedCount() * backup.expectedCount();
            long backupCoverage = (long) backup.fetchedCount() * primary.expectedCount();
            if (primaryCoverage != backupCoverage) return primaryCoverage > backupCoverage ? primary : backup;
        }
        return backup.fetchedCount() > primary.fetchedCount() ? backup : primary;
    }

    private AshareQuoteSnapshot quoteSnapshotWithSource(AshareQuoteSnapshot snapshot, String source) {
        return new AshareQuoteSnapshot(snapshot.quotes(), snapshot.requestedCount(), snapshot.expectedCount(),
                snapshot.fetchedCount(), snapshot.missingCount(), snapshot.complete(), source, snapshot.fetchedAt());
    }

    private AshareQuoteSnapshot fetchTencentAshareQuoteSnapshot(int limit) {
        int requestedCount = Math.max(1, limit);
        try {
            SinaSymbolList universe = fetchSinaSymbols("hs_a", requestedCount);
            Set<String> symbols = new java.util.LinkedHashSet<>(universe.symbols());
            // Tencent quotes have no industry field. Verify Sina's Shenwan securities node
            // so the existing securities/broker exclusion still works during an EastMoney outage.
            SinaSymbolList securities = fetchSinaSymbols("sw2_490100", Integer.MAX_VALUE);
            if (!securities.complete()) {
                throw new IllegalStateException("新浪证券行业清单不完整，无法保留证券/券商排除规则");
            }
            Set<String> securitiesSymbols = new HashSet<>(securities.symbols());
            int expectedCount = universe.expectedCount();
            Set<String> verifiedSymbols = universe.complete() ? verifySinaAshareUniverse(symbols) : Set.of();
            boolean universeVerified = !verifiedSymbols.isEmpty();
            if (universeVerified) {
                symbols = verifiedSymbols;
                expectedCount = symbols.size();
            }
            Map<String, EastMoneyQuote> quotes = new LinkedHashMap<>();
            Set<String> conflicts = new HashSet<>();
            for (EastMoneyQuote quote : fetchTencentQuotes(new ArrayList<>(symbols), Integer.MAX_VALUE)) {
                if (!symbols.contains(quote.symbol()) || conflicts.contains(quote.symbol())) continue;
                EastMoneyQuote previous = quotes.putIfAbsent(quote.symbol(), quote);
                if (previous != null && !sameExecutionQuote(previous, quote)) {
                    quotes.remove(quote.symbol());
                    conflicts.add(quote.symbol());
                }
            }
            if (quotes.isEmpty()) {
                throw new IllegalStateException("腾讯全市场行情返回空数据");
            }
            List<EastMoneyQuote> rows = quotes.values().stream().limit(requestedCount)
                    .map(quote -> securitiesSymbols.contains(quote.symbol()) ? new EastMoneyQuote(
                            quote.symbol(), quote.name(), quote.market(), "证券", quote.latestPrice(),
                            quote.changePercent(), quote.turnoverRate(), quote.volume(), quote.amount(),
                            quote.peRatio(), quote.pbRatio(), quote.peTtm(), quote.sourceName(), quote.quoteUrl(),
                            quote.fetchedAt(), quote.tradeDate(), quote.marketTimestamp(), quote.totalMarketValue(),
                            quote.openPrice(), quote.highPrice(), quote.lowPrice(), quote.realtimeVolumeRatio(),
                            quote.circulatingMarketValue()) : quote)
                    .toList();
            return new AshareQuoteSnapshot(
                    rows, requestedCount, expectedCount, rows.size(), Math.max(0, expectedCount - rows.size()),
                    universeVerified && conflicts.isEmpty() && rows.size() == expectedCount,
                    (universeVerified ? "新浪沪深京A股及科创CDR清单（分市场身份核验）" : "新浪hs_a清单范围")
                            + " + 腾讯行情（本清单" + rows.size() + "/"
                            + (expectedCount > 0 ? expectedCount : "未知")
                            + (universeVerified ? "；独立清单核验）" : "；分市场身份未通过，非东财全集核验）"),
                    rows.stream().map(EastMoneyQuote::fetchedAt).filter(Objects::nonNull)
                            .max(Instant::compareTo).orElseGet(Instant::now)
            );
        } catch (Exception exception) {
            if (exception instanceof CancellationException cancelled) throw cancelled;
            ensureNotInterrupted();
            throw new IllegalStateException("新浪/腾讯全市场备用行情获取失败", exception);
        }
    }

    Set<String> verifySinaAshareUniverse(Set<String> listedSymbols) {
        try {
            Set<String> exchanges = new HashSet<>();
            for (String node : List.of("sh_a", "sz_a", "hs_bjs")) {
                SinaSymbolList market = fetchSinaSymbols(node, Integer.MAX_VALUE);
                if (!market.complete()) return Set.of();
                String prefix = switch (node) {
                    case "sh_a" -> "sh";
                    case "sz_a" -> "sz";
                    default -> "bj";
                };
                for (String symbol : market.symbols()) {
                    if (!(prefix + symbol).equals(tencentCode(symbol)) || !exchanges.add(symbol)) {
                        logger.warn("新浪分市场身份核验失败：节点{}，证券{}市场错误或重复", node, symbol);
                        return Set.of();
                    }
                }
            }
            if (!exchanges.equals(listedSymbols)) {
                logger.warn("新浪分市场身份核验失败：分市场并集{}与hs_a清单{}证券身份不一致",
                        exchanges.size(), listedSymbols.size());
                return Set.of();
            }
            // Sina's hs_a/sh_a omit STAR CDRs (689...), which the original STAR scope includes.
            SinaSymbolList star = fetchSinaSymbols("kcb", Integer.MAX_VALUE);
            if (!star.complete() || star.symbols().stream()
                    .anyMatch(symbol -> !symbol.startsWith("688") && !symbol.startsWith("689"))) {
                logger.warn("新浪分市场身份核验失败：科创板清单不完整或包含范围外证券");
                return Set.of();
            }
            Set<String> starShares = new HashSet<>(star.symbols().stream()
                    .filter(symbol -> symbol.startsWith("688")).toList());
            Set<String> listedStarShares = new HashSet<>(listedSymbols.stream()
                    .filter(symbol -> symbol.startsWith("688")).toList());
            if (!starShares.equals(listedStarShares)) {
                logger.warn("新浪分市场身份核验失败：科创板688清单{}与hs_a的688清单{}证券身份不一致",
                        starShares.size(), listedStarShares.size());
                return Set.of();
            }
            Set<String> verified = new java.util.LinkedHashSet<>(listedSymbols);
            verified.addAll(star.symbols());
            return verified;
        } catch (Exception exception) {
            if (exception instanceof CancellationException cancelled) throw cancelled;
            ensureNotInterrupted();
            logger.warn("新浪分市场证券身份核验未完成：{}", rootMessage(exception));
            return Set.of();
        }
    }

    private SinaSymbolList fetchSinaSymbols(String node, int limit) throws Exception {
        String countUrl = SINA_QUOTE_API + "getHQNodeStockCount?node=" + node;
        int initialCount = objectMapper.readTree(fetchBody(countUrl)).asInt(0);
        if (initialCount <= 0) {
            throw new IllegalStateException("新浪证券总数无效：" + node);
        }
        int target = Math.min(Math.max(1, limit), initialCount);
        int pageCount = Math.min(160, (target + SINA_QUOTE_PAGE_SIZE - 1) / SINA_QUOTE_PAGE_SIZE);
        Set<String> symbols = new java.util.LinkedHashSet<>();
        boolean validIdentities = true;
        for (int page = 1; page <= pageCount && symbols.size() < target; page++) {
            String url = SINA_QUOTE_API + "getHQNodeData?node=" + node + "&page=" + page
                    + "&num=" + SINA_QUOTE_PAGE_SIZE + "&sort=symbol&asc=1";
            JsonNode rows = objectMapper.readTree(fetchBody(url));
            if (rows == null || !rows.isArray()) {
                throw new IllegalStateException("新浪证券清单结构异常：" + node);
            }
            int expectedRows = Math.min(SINA_QUOTE_PAGE_SIZE, target - (page - 1) * SINA_QUOTE_PAGE_SIZE);
            if (rows.size() < expectedRows) {
                logger.warn("新浪证券清单{}第{}页缺行（{}/{}），重新获取当前页一次",
                        node, page, rows.size(), expectedRows);
                rows = objectMapper.readTree(fetchBody(url));
                if (rows == null || !rows.isArray()) {
                    throw new IllegalStateException("新浪证券清单结构异常：" + node + "，第" + page + "页");
                }
                logger.info("新浪证券清单{}第{}页重取返回{}/{}行", node, page, rows.size(), expectedRows);
            }
            for (JsonNode row : rows) {
                String symbol = row.path("code").asText("");
                if (symbol.matches("\\d{6}") && row.path("symbol").asText("").equals(tencentCode(symbol))) {
                    if (!symbols.add(symbol)) validIdentities = false;
                } else {
                    validIdentities = false;
                }
                if (target < initialCount && symbols.size() >= target) break;
            }
        }
        if (symbols.isEmpty()) {
            throw new IllegalStateException("新浪证券清单为空：" + node);
        }
        int finalCount = objectMapper.readTree(fetchBody(countUrl)).asInt(0);
        boolean complete = validIdentities && finalCount == initialCount && symbols.size() == initialCount;
        if (!complete && target == initialCount) {
            logger.warn("新浪证券清单核验未通过：节点{}，起始总数{}，结束总数{}，唯一证券数{}，身份及去重校验{}",
                    node, initialCount, finalCount, symbols.size(), validIdentities ? "通过" : "未通过");
        }
        return new SinaSymbolList(finalCount == initialCount ? initialCount : 0, List.copyOf(symbols),
                complete);
    }

    private record SinaSymbolList(int expectedCount, List<String> symbols, boolean complete) {}

    AshareQuoteSnapshot fetchEastMoneyQuoteSnapshot(int limit) {
        int requestedCount = Math.max(1, limit);
        int pageSize = Math.min(MAX_QUOTE_PAGE_SIZE, Math.max(50, requestedCount));
        Map<String, EastMoneyQuote> merged = new LinkedHashMap<>();
        Set<String> conflictingSymbols = new HashSet<>();
        RuntimeException pageFailure = null;
        int reportedTotal = 0;
        boolean reportedTotalConsistent = true;
        int observedPageCapacity = 0;
        int fetchTarget = requestedCount;
        int missingPageNumber = 0;
        boolean paginationFinished = false;
        int maxPages = 160;

        for (int pageNumber = 1; pageNumber <= maxPages; pageNumber++) {
            AshareQuotePage page;
            try {
                page = fetchSnapshotPage(pageNumber, pageSize);
            } catch (RuntimeException exception) {
                ensureNotInterrupted();
                if (exception instanceof CancellationException cancelled) throw cancelled;
                pageFailure = exception;
                // A single failed middle page can be retried after the remaining full-market pages.
                // A second failure stops the pass instead of probing every page during an outage.
                if (missingPageNumber == 0 && reportedTotalConsistent && reportedTotal > 0
                        && requestedCount >= reportedTotal) {
                    missingPageNumber = pageNumber;
                    continue;
                }
                break;
            }
            if (page == null) {
                break;
            }
            // An empty page is the provider's normal page-after-end sentinel; its total is not authoritative.
            if (page.quotes().isEmpty()) {
                paginationFinished = true;
                break;
            }
            if (observedPageCapacity == 0) {
                observedPageCapacity = Math.min(pageSize, page.quotes().size());
            }
            if (page.totalCount() <= 0) {
                reportedTotalConsistent = false;
            } else {
                if (reportedTotal > 0 && reportedTotal != page.totalCount()) {
                    reportedTotalConsistent = false;
                }
                if (reportedTotal == 0) {
                    reportedTotal = page.totalCount();
                }
                fetchTarget = Math.min(requestedCount, reportedTotal);
            }
            mergeQuotePage(merged, conflictingSymbols, page.quotes());
            // Recover a skipped page after the known page range, without requiring an extra
            // sentinel request: EastMoney can return rc=102/data=null beyond its last page.
            boolean reachedKnownEnd = missingPageNumber > 0 && reportedTotalConsistent && reportedTotal > 0
                    && conflictingSymbols.isEmpty() && observedPageCapacity > 0
                    && (long) pageNumber * observedPageCapacity >= reportedTotal;
            if (merged.size() >= fetchTarget || reachedKnownEnd) {
                paginationFinished = true;
                break;
            }
        }

        if (missingPageNumber > 0 && paginationFinished && reportedTotalConsistent) {
            ensureNotInterrupted();
            try {
                // This final attempt is deliberately not wrapped in the immediate page retry loop.
                AshareQuotePage recovered = fetchAshareQuotePage(missingPageNumber, pageSize);
                ensureNotInterrupted();
                if (recovered != null && !recovered.quotes().isEmpty()) {
                    if (recovered.totalCount() <= 0 || recovered.totalCount() != reportedTotal) {
                        reportedTotalConsistent = false;
                    }
                    mergeQuotePage(merged, conflictingSymbols, recovered.quotes());
                    missingPageNumber = 0;
                    pageFailure = null;
                }
            } catch (RuntimeException exception) {
                ensureNotInterrupted();
                if (exception instanceof CancellationException cancelled) throw cancelled;
                pageFailure = exception;
            }
        }

        int expectedCount = reportedTotal > 0 && reportedTotalConsistent ? reportedTotal : 0;
        fetchTarget = expectedCount > 0 ? Math.min(requestedCount, expectedCount) : requestedCount;
        List<EastMoneyQuote> quotes = merged.values().stream().limit(fetchTarget).toList();
        if (quotes.isEmpty()) {
            if (pageFailure != null) {
                throw new IllegalStateException("A股全市场实时行情获取失败：" + rootMessage(pageFailure), pageFailure);
            }
            throw new IllegalStateException("A股全市场实时行情返回空数据");
        }

        int fetchedCount = quotes.size();
        int missingCount = Math.max(0, expectedCount - fetchedCount);
        String source = quotes.stream()
                .map(EastMoneyQuote::sourceName)
                .filter(value -> value != null && !value.isBlank())
                .distinct()
                .collect(java.util.stream.Collectors.joining(" + "));
        return new AshareQuoteSnapshot(
                quotes,
                requestedCount,
                expectedCount,
                fetchedCount,
                missingCount,
                expectedCount > 0 && fetchedCount == expectedCount && merged.size() == expectedCount
                        && conflictingSymbols.isEmpty() && missingPageNumber == 0 && pageFailure == null,
                source.isBlank() ? "行情源未标注" : source,
                quotes.stream()
                        .map(EastMoneyQuote::fetchedAt)
                        .filter(java.util.Objects::nonNull)
                        .max(Instant::compareTo)
                        .orElseGet(Instant::now)
        );
    }

    private void mergeQuotePage(Map<String, EastMoneyQuote> merged, Set<String> conflictingSymbols,
                                List<EastMoneyQuote> quotes) {
        for (EastMoneyQuote quote : quotes) {
            String symbol = quote.symbol();
            if (symbol == null || symbol.isBlank() || conflictingSymbols.contains(symbol)) continue;
            EastMoneyQuote previous = merged.putIfAbsent(symbol, quote);
            if (previous != null && !sameExecutionQuote(previous, quote)) {
                merged.remove(symbol);
                conflictingSymbols.add(symbol);
            }
        }
    }

    private boolean sameExecutionQuote(EastMoneyQuote first, EastMoneyQuote second) {
        return sameDecimal(first.latestPrice(), second.latestPrice())
                && sameDecimal(first.openPrice(), second.openPrice())
                && sameDecimal(first.changePercent(), second.changePercent())
                && sameDecimal(first.volume(), second.volume())
                && Objects.equals(first.tradeDate(), second.tradeDate())
                && Objects.equals(first.marketTimestamp(), second.marketTimestamp());
    }

    private boolean sameDecimal(BigDecimal first, BigDecimal second) {
        return first == second || first != null && second != null && first.compareTo(second) == 0;
    }

    private AshareQuotePage fetchSnapshotPage(int pageNumber, int pageSize) {
        RuntimeException failure = null;
        for (int attempt = 1; attempt <= SNAPSHOT_PAGE_ATTEMPTS; attempt++) {
            ensureNotInterrupted();
            try {
                AshareQuotePage page = fetchAshareQuotePage(pageNumber, pageSize);
                ensureNotInterrupted();
                return page;
            } catch (RuntimeException exception) {
                ensureNotInterrupted();
                if (exception instanceof CancellationException cancelled) throw cancelled;
                failure = exception;
                if (attempt < SNAPSHOT_PAGE_ATTEMPTS) {
                    logger.warn("A股全市场行情第 {} 页瞬时失败，将从当前页续抓：{}",
                            pageNumber, rootMessage(exception));
                }
            }
        }
        throw failure == null
                ? new IllegalStateException("A股全市场行情分页获取失败：" + pageNumber)
                : failure;
    }

    public List<EastMoneyQuote> fetchAshareQuotes() {
        return fetchAshareQuotes(500);
    }

    private String rootMessage(Throwable throwable) {
        Throwable cursor = throwable;
        while (cursor.getCause() != null) {
            cursor = cursor.getCause();
        }
        String message = cursor.getMessage();
        if (message == null || message.isBlank()) {
            message = throwable.getMessage();
        }
        return message == null || message.isBlank() ? "未知错误" : message;
    }

    public List<EastMoneyQuote> fetchAshareQuotesByPage(int pageNumber, int pageSize) {
        return fetchAshareQuotePage(pageNumber, pageSize).quotes();
    }

    String ashareQuotePageUrl(int pageNumber, int pageSize) {
        int safePageNumber = Math.max(1, pageNumber);
        int safePageSize = Math.max(1, Math.min(MAX_QUOTE_PAGE_SIZE, pageSize));
        return properties.eastmoneyQuoteUrl()
                + "?pn=" + safePageNumber
                + "&pz=" + safePageSize
                + "&po=1"
                + "&fid=f12"
                + "&fs=" + A_SHARE_FILTER
                + "&fields=" + QUOTE_FIELDS;
    }

    AshareQuotePage fetchAshareQuotePage(int pageNumber, int pageSize) {
        String url = ashareQuotePageUrl(pageNumber, pageSize);
        try {
            JsonNode data = fetchQuoteRoot(url).path("data");
            JsonNode diff = data.path("diff");
            List<EastMoneyQuote> quotes = new ArrayList<>();
            Instant fetchedAt = Instant.now();
            for (JsonNode item : diffItems(diff)) {
                readQuote(item, fetchedAt).ifPresent(quotes::add);
            }
            return new AshareQuotePage(data.path("total").asInt(0), quotes);
        } catch (Exception exception) {
            if (exception instanceof CancellationException cancelled) throw cancelled;
            ensureNotInterrupted();
            throw new IllegalStateException("东方财富行情数据获取失败", exception);
        }
    }

    public List<EastMoneyQuote> fetchTencentQuotes(List<String> symbols, int limit) {
        List<String> tencentSymbols = symbols.stream()
                .map(this::tencentCode)
                .filter(code -> code != null)
                .distinct()
                .toList();
        List<EastMoneyQuote> quotes = new ArrayList<>();
        Instant fetchedAt = Instant.now();
        Exception lastException = null;
        int attempts = 1;
        for (int start = 0; start < tencentSymbols.size(); start += 60) {
            int end = Math.min(start + 60, tencentSymbols.size());
            String url = "https://qt.gtimg.cn/q=" + String.join(",", tencentSymbols.subList(start, end));
            try {
                String body = fetchTencentBody(url, attempts);
                ensureNotInterrupted();
                for (String line : body.split(";")) {
                    readTencentQuote(line, fetchedAt).ifPresent(quotes::add);
                }
            } catch (Exception exception) {
                if (exception instanceof CancellationException cancelled) throw cancelled;
                ensureNotInterrupted();
                lastException = exception;
            }
        }
        if (quotes.isEmpty() && lastException != null) {
            throw new IllegalStateException("腾讯行情数据获取失败", lastException);
        }
        return quotes.stream()
                .sorted(java.util.Comparator.comparing(EastMoneyQuote::amount, java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())))
                .limit(limit)
                .toList();
    }

    public List<EastMoneyQuote> fetchEastMoneyQuotesBySymbols(List<String> symbols, int limit) {
        List<String> secIds = symbols.stream()
                .map(this::secId)
                .filter(code -> code != null)
                .distinct()
                .toList();
        List<EastMoneyQuote> quotes = new ArrayList<>();
        Instant fetchedAt = Instant.now();
        Exception lastException = null;
        for (int start = 0; start < secIds.size(); start += 80) {
            int end = Math.min(start + 80, secIds.size());
            String url = "https://push2.eastmoney.com/api/qt/ulist.np/get"
                    + "?secids=" + String.join(",", secIds.subList(start, end))
                    + "&fields=" + QUOTE_FIELDS;
            try {
                JsonNode diff = fetchQuoteRoot(url).path("data").path("diff");
                if (diff.isObject()) {
                    Iterator<JsonNode> elements = diff.elements();
                    while (elements.hasNext()) {
                        readQuote(elements.next(), fetchedAt).ifPresent(quotes::add);
                    }
                } else if (diff.isArray()) {
                    for (JsonNode item : diff) {
                        readQuote(item, fetchedAt).ifPresent(quotes::add);
                    }
                }
            } catch (Exception exception) {
                lastException = exception;
            }
            if (quotes.size() >= limit) {
                return quotes.stream().limit(limit).toList();
            }
        }
        if (quotes.isEmpty() && lastException != null) {
            throw new IllegalStateException("东方财富批量行情数据获取失败", lastException);
        }
        return quotes.stream().limit(limit).toList();
    }

    /**
     * 批量获取全球市场行情。secid 由调用方直接给定（东财体系：100.=全球指数、107.=美交所 ETF），
     * 不经过只认 A 股的 {@link #secId(String)}；官网同源接口返回原始整数，按各行精度还原。
     */
    public List<EastMoneyGlobalQuote> fetchGlobalQuotes(List<String> secids) {
        if (secids == null || secids.isEmpty()) {
            return List.of();
        }
        List<EastMoneyGlobalQuote> quotes = new ArrayList<>();
        Exception lastException = null;
        for (int start = 0; start < secids.size(); start += 80) {
            int end = Math.min(start + 80, secids.size());
            String filter = secids.subList(start, end).stream().map(secid -> "i:" + secid)
                    .collect(java.util.stream.Collectors.joining(","));
            String url = "https://data.eastmoney.com/dataapi/bkzj/getbkzj"
                    + "?key=" + encodeQueryValue(GLOBAL_QUOTE_FIELDS)
                    + "&code=" + encodeQueryValue(filter);
            try {
                for (JsonNode item : diffItems(fetchQuoteRoot(url).path("data").path("diff"))) {
                    readGlobalQuote(item).ifPresent(quotes::add);
                }
            } catch (Exception exception) {
                lastException = exception;
            }
        }
        if (quotes.isEmpty()) {
            throw new IllegalStateException("东方财富全球行情未返回有效数据", lastException);
        }
        return quotes;
    }

    java.util.Optional<EastMoneyGlobalQuote> readGlobalQuote(JsonNode item) {
        String code = text(item, "f12");
        if (code == null || code.isBlank()) {
            return java.util.Optional.empty();
        }
        Instant quoteTime = epochSecond(item, "f124");
        int priceScale = item.path("f1").asInt(2);
        int changeScale = item.path("f152").asInt(2);
        return java.util.Optional.of(new EastMoneyGlobalQuote(
                code,
                text(item, "f14"),
                scaled(item, "f2", priceScale),
                scaled(item, "f3", changeScale),
                scaled(item, "f4", priceScale),
                scaled(item, "f18", priceScale),
                integer(item, "f13"),
                quoteTime
        ));
    }

    public List<EastMoneyIntradayPoint> fetchIntradayTrends(String symbol) {
        RuntimeException primaryFailure = null;
        try {
            List<EastMoneyIntradayPoint> points = fetchTencentIntradayTrends(symbol);
            if (!points.isEmpty()) {
                return points;
            }
        } catch (RuntimeException exception) {
            primaryFailure = exception;
        }

        try {
            List<EastMoneyIntradayPoint> points = fetchEastMoneyIntradayTrends(symbol);
            if (!points.isEmpty()) {
                return points;
            }
        } catch (RuntimeException exception) {
            if (primaryFailure != null) {
                exception.addSuppressed(primaryFailure);
            }
            throw new IllegalStateException("当天分时数据获取失败：" + symbol, exception);
        }

        if (primaryFailure != null) {
            throw primaryFailure;
        }
        return List.of();
    }

    /** Real minute OHLCV only: Tencent snapshots synthesize high/low from one sampled price. */
    public List<EastMoneyIntradayPoint> fetchIntradayOhlcv(String symbol) {
        return fetchEastMoneyIntradayTrends(symbol);
    }

    private List<EastMoneyIntradayPoint> fetchEastMoneyIntradayTrends(String symbol) {
        String secId = secId(symbol);
        if (secId == null) {
            return List.of();
        }
        String url = "https://push2his.eastmoney.com/api/qt/stock/trends2/get"
                + "?secid=" + encodeQueryValue(secId)
                + "&fields1=f1,f2,f3,f4,f5,f6,f7,f8,f9,f10,f11,f12,f13"
                + "&fields2=f51,f52,f53,f54,f55,f56,f57,f58"
                + "&iscr=0"
                + "&iscca=0"
                + "&ndays=1";
        try {
            String body = new String(fetchBytesWithCurl(url, null, "https://quote.eastmoney.com/", 3, 5, 7, 0), StandardCharsets.UTF_8);
            JsonNode trends = objectMapper.readTree(body)
                    .path("data")
                    .path("trends");
            if (!trends.isArray() || trends.isEmpty()) {
                return List.of();
            }
            List<EastMoneyIntradayPoint> points = new ArrayList<>();
            for (JsonNode item : trends) {
                readIntradayPoint(symbol, item.asText()).ifPresent(points::add);
            }
            return points;
        } catch (Exception exception) {
            throw new IllegalStateException("东方财富当天分时数据获取失败：" + symbol, exception);
        }
    }

    public List<EastMoneyIntradayPoint> fetchSinaIntradayTrends(String symbol) {
        String code = tencentCode(symbol);
        if (code == null) {
            return List.of();
        }
        String url = "https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData"
                + "?symbol=" + encodeQueryValue(code) + "&scale=1&ma=no&datalen=320";
        try {
            byte[] body = fetchBytesOnceWithCurl(url, null, "https://finance.sina.com.cn/", 3, 5, 7, 0);
            return readSinaIntradayPoints(symbol, objectMapper.readTree(body));
        } catch (CancellationException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalStateException("新浪分时数据获取失败：" + symbol, exception);
        }
    }

    List<EastMoneyIntradayPoint> readSinaIntradayPoints(String symbol, JsonNode rows) {
        if (rows == null || !rows.isArray()) {
            return List.of();
        }
        List<EastMoneyIntradayPoint> points = new ArrayList<>();
        LocalDate tradeDate = null;
        BigDecimal totalShares = BigDecimal.ZERO;
        BigDecimal totalAmount = BigDecimal.ZERO;
        for (JsonNode row : rows) {
            LocalDateTime minute;
            try {
                minute = LocalDateTime.parse(row.path("day").asText().replace(' ', 'T'));
            } catch (DateTimeException exception) {
                continue;
            }
            BigDecimal close = positiveOrNull(decimal(row.path("close").asText(null)));
            BigDecimal shares = decimal(row.path("volume").asText(null));
            BigDecimal amount = decimal(row.path("amount").asText(null));
            if (close == null || shares == null || amount == null || shares.signum() < 0 || amount.signum() < 0) {
                continue;
            }
            if (!minute.toLocalDate().equals(tradeDate)) {
                tradeDate = minute.toLocalDate();
                totalShares = BigDecimal.ZERO;
                totalAmount = BigDecimal.ZERO;
            }
            totalShares = totalShares.add(shares);
            totalAmount = totalAmount.add(amount);
            BigDecimal average = totalShares.signum() > 0
                    ? totalAmount.divide(totalShares, 4, RoundingMode.HALF_UP) : null;
            points.add(new EastMoneyIntradayPoint(symbol, minute, decimal(row.path("open").asText(null)),
                    close, decimal(row.path("high").asText(null)), decimal(row.path("low").asText(null)),
                    shares.movePointLeft(2), amount, average));
        }
        return points;
    }

    /** Two dated index sessions; explicit codes prevent confusing Shanghai index 000001 with a stock. */
    public synchronized List<EastMoneyIntradayPoint> fetchIndexIntradayTrends(String indexCode) {
        String secId = switch (indexCode) {
            case "sh000001" -> "1.000001";
            case "sz399106" -> "0.399106";
            default -> throw new IllegalArgumentException("不支持的量额指数：" + indexCode);
        };
        Instant now = Instant.now();
        CachedIndexMinutes cached = indexMinuteCache.get(indexCode);
        if (cached != null && now.isBefore(cached.expiresAt())) return cached.points();
        String url = "https://push2his.eastmoney.com/api/qt/stock/trends2/get?secid=" + secId
                + "&fields1=f1,f2,f3,f4,f5,f6,f7,f8,f9,f10,f11,f12,f13"
                + "&fields2=f51,f52,f53,f54,f55,f56,f57,f58&iscr=0&iscca=0&ndays=2";
        List<EastMoneyIntradayPoint> points = new ArrayList<>();
        try {
            JsonNode rows = objectMapper.readTree(fetchIndexIntradayBody(url)).path("data").path("trends");
            if (rows.isArray()) for (JsonNode row : rows) readIntradayPoint(indexCode, row.asText()).ifPresent(points::add);
        } catch (Exception exception) {
            logger.warn("指数两日分时暂不可用：{}", indexCode);
        }
        List<EastMoneyIntradayPoint> result = List.copyOf(points);
        indexMinuteCache.put(indexCode, new CachedIndexMinutes(result, Instant.now().plusSeconds(result.isEmpty() ? 10 : 60)));
        return result;
    }

    String fetchIndexIntradayBody(String url) {
        // A single bounded request per index. Do not multiply latency through the generic remote retry loop.
        return new String(fetchBytesOnceWithCurl(url, null, "https://quote.eastmoney.com/", 2, 4, 5, 0), StandardCharsets.UTF_8);
    }

    private record CachedIndexMinutes(List<EastMoneyIntradayPoint> points, Instant expiresAt) {}

    private List<EastMoneyIntradayPoint> fetchTencentIntradayTrends(String symbol) {
        String code = tencentCode(symbol);
        if (code == null) {
            return List.of();
        }
        String url = "https://web.ifzq.gtimg.cn/appstock/app/minute/query?code=" + code;
        try {
            String body = new String(fetchBytesWithCurl(url, null, "https://gu.qq.com/", 3, 6, 8, 0), StandardCharsets.UTF_8);
            JsonNode data = objectMapper.readTree(body)
                    .path("data")
                    .path(code)
                    .path("data");
            JsonNode rows = data.path("data");
            if (!rows.isArray() || rows.isEmpty()) {
                return List.of();
            }
            return readTencentIntradayPoints(symbol, data.path("date").asText(null), rows);
        } catch (Exception exception) {
            throw new IllegalStateException("腾讯当天分时数据获取失败：" + symbol, exception);
        }
    }

    public Optional<EastMoneyFundFlowSnapshot> fetchFundFlowSnapshot(String symbol) {
        String secId = secId(symbol);
        if (secId == null) {
            return Optional.empty();
        }
        String url = configured(
                properties == null ? null : properties.eastmoneyFundFlowUrl(),
                LiveDataProperties.DEFAULT_EASTMONEY_FUND_FLOW_URL
        )
                + "?fltt=2"
                + "&invt=2"
                + "&secids=" + encodeQueryValue(secId)
                + "&fields=" + FUND_FLOW_FIELDS;
        try {
            JsonNode diff = fetchQuoteRoot(url).path("data").path("diff");
            Instant fetchedAt = Instant.now();
            for (JsonNode item : diffItems(diff)) {
                Optional<EastMoneyFundFlowSnapshot> snapshot = readFundFlowSnapshot(item, symbol, fetchedAt, quoteUrl(symbol));
                if (snapshot.isPresent() && hasFundFlowValues(snapshot.get())) {
                    return snapshot;
                }
            }
            return fetchLatestFundFlowDaySnapshot(symbol, secId, fetchedAt);
        } catch (Exception exception) {
            try {
                return fetchLatestFundFlowDaySnapshot(symbol, secId, Instant.now());
            } catch (Exception fallbackException) {
                fallbackException.addSuppressed(exception);
                throw new IllegalStateException("东方财富资金流数据获取失败：" + symbol, fallbackException);
            }
        }
    }

    public Map<String, EastMoneyFundFlowSnapshot> fetchFundFlowSnapshots(List<String> symbols) {
        String url = fundFlowBatchUrl(symbols);
        if (url == null) {
            return Map.of();
        }
        try {
            JsonNode diff = fetchQuoteRoot(url).path("data").path("diff");
            return readFundFlowSnapshots(diff, Instant.now());
        } catch (Exception exception) {
            throw new IllegalStateException("东方财富批量资金流数据获取失败", exception);
        }
    }

    public List<EastMoneyIndustryFundFlowSnapshot> fetchIndustryFundFlows() {
        String url = industryFundFlowUrl();
        try {
            JsonNode data = fetchQuoteRoot(url).path("data");
            List<EastMoneyIndustryFundFlowSnapshot> snapshots = readIndustryFundFlows(
                    data.path("diff"), Instant.now(), url);
            int expectedCount = data.path("total").asInt(0);
            long uniqueCount = snapshots.stream().map(EastMoneyIndustryFundFlowSnapshot::code).distinct().count();
            if (expectedCount <= 0 || snapshots.size() != expectedCount || uniqueCount != expectedCount) {
                throw new IllegalStateException("行业资金流返回范围不完整：预期 " + expectedCount
                        + " 个行业，实际 " + uniqueCount + " 个");
            }
            return snapshots;
        } catch (Exception exception) {
            throw new IllegalStateException("东方财富行业资金流数据获取失败", exception);
        }
    }

    String industryFundFlowUrl() {
        // The official bkzj/hy.html chart feed remains available when push2 closes TLS connections.
        return "https://data.eastmoney.com/dataapi/bkzj/getbkzj"
                + "?key=" + encodeQueryValue(INDUSTRY_FUND_FLOW_FIELDS)
                + "&code=" + encodeQueryValue(INDUSTRY_FUND_FLOW_FILTER);
    }

    public List<EastMoneyStockFundFlowRank> fetchBoardStockFundFlowRanks(String boardCode, int limit, boolean ascending) {
        if (boardCode == null || !BOARD_CODE_PATTERN.matcher(boardCode).matches()) {
            return List.of();
        }
        int safeLimit = Math.min(Math.max(limit, 1), 50);
        String cacheKey = boardCode + ":" + safeLimit + ":" + (ascending ? "asc" : "desc");
        Instant now = Instant.now();
        CachedBoardStockFundFlows cached = boardStockFundFlowCache.get(cacheKey);
        if (cached != null && now.isBefore(cached.expiresAt())) {
            return cached.ranks();
        }
        String url = boardStockFundFlowUrl(boardCode, safeLimit, ascending);
        try {
            JsonNode diff = fetchQuoteRoot(url).path("data").path("diff");
            List<EastMoneyStockFundFlowRank> ranks = readBoardStockFundFlowRanks(diff, Instant.now(), url);
            boardStockFundFlowCache.put(
                    cacheKey,
                    new CachedBoardStockFundFlows(ranks, now.plusSeconds(BOARD_STOCK_FUND_FLOW_CACHE_SECONDS))
            );
            return ranks;
        } catch (Exception exception) {
            throw new IllegalStateException("东方财富板块个股资金流获取失败：" + boardCode, exception);
        }
    }

    String boardStockFundFlowUrl(String boardCode, int limit, boolean ascending) {
        return "https://push2delay.eastmoney.com/api/qt/clist/get"
                + "?pn=1"
                + "&pz=" + limit
                + "&po=" + (ascending ? "0" : "1")
                + "&np=1"
                + "&ut=bd1d9ddb04089700cf9c27f6f7426281"
                + "&fltt=2"
                + "&invt=2"
                + "&fid=f62"
                + "&fs=" + encodeQueryValue("b:" + boardCode + " f:!50")
                + "&fields=" + encodeQueryValue(BOARD_STOCK_FUND_FLOW_FIELDS);
    }

    List<EastMoneyStockFundFlowRank> readBoardStockFundFlowRanks(JsonNode diff, Instant fetchedAt, String sourceUrl) {
        List<EastMoneyStockFundFlowRank> ranks = new ArrayList<>();
        for (JsonNode item : diffItems(diff)) {
            readBoardStockFundFlowRank(item, fetchedAt, sourceUrl).ifPresent(ranks::add);
        }
        return List.copyOf(ranks);
    }

    Optional<EastMoneyStockFundFlowRank> readBoardStockFundFlowRank(JsonNode item, Instant fetchedAt, String sourceUrl) {
        String symbol = text(item, "f12");
        String name = text(item, "f14");
        if (symbol == null || name == null) {
            return Optional.empty();
        }
        Instant marketTimestamp = epochSecond(item, "f124");
        return Optional.of(new EastMoneyStockFundFlowRank(
                symbol,
                name,
                decimal(item, "f2"),
                decimal(item, "f3"),
                decimal(item, "f62"),
                decimal(item, "f184"),
                decimal(item, "f66"),
                decimal(item, "f72"),
                marketTimestamp,
                tradeDate(marketTimestamp),
                "东方财富板块个股资金流",
                sourceUrl,
                fetchedAt
        ));
    }

    String fundFlowBatchUrl(List<String> symbols) {
        List<String> secIds = symbols == null ? List.of() : symbols.stream()
                .map(this::secId)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .toList();
        if (secIds.isEmpty()) {
            return null;
        }
        return configured(
                properties == null ? null : properties.eastmoneyFundFlowUrl(),
                LiveDataProperties.DEFAULT_EASTMONEY_FUND_FLOW_URL
        )
                + "?fltt=2"
                + "&invt=2"
                + "&secids=" + encodeQueryValue(String.join(",", secIds))
                + "&fields=" + encodeQueryValue(FUND_FLOW_FIELDS);
    }

    Map<String, EastMoneyFundFlowSnapshot> readFundFlowSnapshots(JsonNode diff, Instant fetchedAt) {
        Map<String, EastMoneyFundFlowSnapshot> snapshots = new LinkedHashMap<>();
        for (JsonNode item : diffItems(diff)) {
            readFundFlowSnapshot(item, null, fetchedAt, null)
                    .filter(this::hasFundFlowValues)
                    .ifPresent(snapshot -> snapshots.put(snapshot.symbol(), snapshot));
        }
        return Map.copyOf(snapshots);
    }

    List<EastMoneyIndustryFundFlowSnapshot> readIndustryFundFlows(JsonNode diff, Instant fetchedAt, String sourceUrl) {
        List<EastMoneyIndustryFundFlowSnapshot> snapshots = new ArrayList<>();
        for (JsonNode item : diffItems(diff)) {
            readIndustryFundFlow(item, fetchedAt, sourceUrl).ifPresent(snapshots::add);
        }
        return List.copyOf(snapshots);
    }

    public LocalDate fetchLatestLimitPoolDate(LocalDate today) {
        String url = limitPoolUrl("getTopicZTPool", today, "fbt:asc", 1);
        LocalDate latest = latestPoolDate(fetchPoolData(url));
        if (latest.isAfter(today)) throw new IllegalStateException("涨停池来源交易日晚于当前日期：" + latest);
        return latest;
    }

    public List<EastMoneyLimitUpPoolEntry> fetchLimitUpPool(LocalDate date) {
        String url = limitPoolUrl("getTopicZTPool", date, "fbt:asc");
        try {
            JsonNode pool = poolForDate(fetchPoolData(url), date);
            return readLimitUpPoolEntries(pool);
        } catch (Exception exception) {
            throw new IllegalStateException("东方财富涨停池数据获取失败", exception);
        }
    }

    public List<EastMoneyBrokenBoardPoolEntry> fetchBrokenBoardPool(LocalDate date) {
        String url = limitPoolUrl("getTopicZBPool", date, "fbt:asc");
        try {
            JsonNode pool = poolForDate(fetchPoolData(url), date);
            return readBrokenBoardPoolEntries(pool);
        } catch (Exception exception) {
            throw new IllegalStateException("东方财富炸板池数据获取失败", exception);
        }
    }

    public List<EastMoneyLimitDownPoolEntry> fetchLimitDownPool(LocalDate date) {
        String url = limitPoolUrl("getTopicDTPool", date, "fund:asc");
        try {
            JsonNode pool = poolForDate(fetchPoolData(url), date);
            return readLimitDownPoolEntries(pool);
        } catch (Exception exception) {
            throw new IllegalStateException("东方财富跌停池数据获取失败", exception);
        }
    }

    private JsonNode fetchPoolData(String url) {
        try {
            return objectMapper.readTree(fetchBodyWithCurl(url, null, "https://quote.eastmoney.com/")).path("data");
        } catch (java.io.IOException failure) {
            throw new IllegalStateException("无法解析东方财富板池数据", failure);
        }
    }

    private LocalDate latestPoolDate(JsonNode data) {
        try {
            return LocalDate.parse(data.path("qdate").asText(), DateTimeFormatter.BASIC_ISO_DATE);
        } catch (DateTimeException failure) {
            throw new IllegalStateException("板池缺少有效的最新交易日", failure);
        }
    }

    JsonNode poolForDate(JsonNode data, LocalDate requested) {
        // qdate is the latest published session even when the request selects older historical rows.
        LocalDate latest = latestPoolDate(data);
        LocalDate date = requested == null ? LocalDate.now(CHINA_MARKET_ZONE) : requested;
        if (date.isAfter(latest)) throw new IllegalStateException("板池最新交易日为 " + latest + "，尚无 " + date + " 的数据");
        return data.path("pool");
    }

    String limitPoolUrl(String topic, LocalDate date, String sort) {
        return limitPoolUrl(topic, date, sort, 10000);
    }

    private String limitPoolUrl(String topic, LocalDate date, String sort, int pageSize) {
        LocalDate safeDate = date == null ? LocalDate.now(CHINA_MARKET_ZONE) : date;
        return "https://push2ex.eastmoney.com/" + topic
                + "?ut=7eea3edcaed734bea9cbfc24409ed989"
                + "&dpt=wz.ztzt"
                + "&Pageindex=0"
                + "&pagesize=" + pageSize
                + "&sort=" + encodeQueryValue(sort)
                + "&date=" + safeDate.format(DateTimeFormatter.BASIC_ISO_DATE);
    }

    List<EastMoneyLimitUpPoolEntry> readLimitUpPoolEntries(JsonNode pool) {
        List<EastMoneyLimitUpPoolEntry> entries = new ArrayList<>();
        for (JsonNode item : poolItems(pool)) {
            String symbol = text(item, "c");
            String name = text(item, "n");
            if (symbol == null || symbol.isBlank() || name == null) {
                continue;
            }
            JsonNode stat = item.path("zttj");
            entries.add(new EastMoneyLimitUpPoolEntry(
                    symbol,
                    name,
                    text(item, "hybk"),
                    scaledThousandth(item, "p"),
                    decimal(item, "zdp"),
                    decimal(item, "amount"),
                    decimal(item, "hs"),
                    decimal(item, "ltsz"),
                    Math.max(0, integer(item, "lbc")),
                    stat.path("days").asInt(0),
                    stat.path("ct").asInt(0),
                    decimal(item, "fund"),
                    sealTime(item, "fbt"),
                    sealTime(item, "lbt"),
                    Math.max(0, integer(item, "zbc"))
            ));
        }
        return List.copyOf(entries);
    }

    List<EastMoneyBrokenBoardPoolEntry> readBrokenBoardPoolEntries(JsonNode pool) {
        if (pool == null || !pool.isArray()) {
            throw new IllegalStateException("炸板池响应结构缺失，无法确认炸板家数");
        }
        List<EastMoneyBrokenBoardPoolEntry> entries = new ArrayList<>();
        for (JsonNode item : poolItems(pool)) {
            String symbol = text(item, "c");
            String name = text(item, "n");
            if (symbol == null || symbol.isBlank() || name == null) {
                continue;
            }
            entries.add(new EastMoneyBrokenBoardPoolEntry(
                    symbol,
                    name,
                    text(item, "hybk"),
                    scaledThousandth(item, "p"),
                    scaledThousandth(item, "ztp"),
                    decimal(item, "zdp"),
                    decimal(item, "amount"),
                    sealTime(item, "fbt"),
                    Math.max(0, integer(item, "zbc"))
            ));
        }
        return List.copyOf(entries);
    }

    List<EastMoneyLimitDownPoolEntry> readLimitDownPoolEntries(JsonNode pool) {
        if (pool == null || !pool.isArray()) {
            throw new IllegalStateException("跌停池响应结构缺失，无法确认跌停家数");
        }
        List<EastMoneyLimitDownPoolEntry> entries = new ArrayList<>();
        for (JsonNode item : poolItems(pool)) {
            String symbol = text(item, "c");
            String name = text(item, "n");
            if (symbol == null || symbol.isBlank() || name == null) {
                continue;
            }
            JsonNode days = item.path("days");
            Integer consecutiveBoards = days.isIntegralNumber() && days.canConvertToInt() && days.intValue() > 0
                    ? days.intValue() : null;
            entries.add(new EastMoneyLimitDownPoolEntry(
                    symbol,
                    name,
                    text(item, "hybk"),
                    scaledThousandth(item, "p"),
                    decimal(item, "zdp"),
                    decimal(item, "amount"),
                    decimal(item, "fund"),
                    sealTime(item, "lbt"),
                    Math.max(0, integer(item, "oc")),
                    consecutiveBoards
            ));
        }
        return List.copyOf(entries);
    }

    private Iterable<JsonNode> poolItems(JsonNode pool) {
        if (pool == null || !pool.isArray()) {
            return List.of();
        }
        return pool;
    }

    private BigDecimal scaledThousandth(JsonNode node, String field) {
        BigDecimal raw = decimal(node, field);
        if (raw == null) {
            return null;
        }
        return raw.divide(new BigDecimal("1000"), 3, RoundingMode.HALF_UP).stripTrailingZeros();
    }

    private LocalTime sealTime(JsonNode node, String field) {
        int raw = integer(node, field);
        if (raw <= 0) {
            return null;
        }
        try {
            return LocalTime.of(raw / 10000, (raw / 100) % 100, raw % 100);
        } catch (DateTimeException exception) {
            return null;
        }
    }

    /**
     * 指数日 K 量能条：tencentCode 形如 sh000001（上证指数）/ sz399106（深证综指）。
     */
    public List<EastMoneyIndexVolumeBar> fetchIndexDailyVolumeBars(String tencentCode, int days) {
        int safeDays = Math.max(2, Math.min(days, 30));
        String url = "https://web.ifzq.gtimg.cn/appstock/app/fqkline/get"
                + "?param=" + encodeQueryValue(tencentCode + ",day,,," + safeDays + ",qfq");
        try {
            JsonNode rows = objectMapper.readTree(fetchBodyWithCurl(url, null, "https://gu.qq.com/"))
                    .path("data")
                    .path(tencentCode);
            JsonNode dailyRows = rows.path("qfqday");
            if (!dailyRows.isArray() || dailyRows.isEmpty()) {
                dailyRows = rows.path("day");
            }
            return readIndexVolumeBars(dailyRows);
        } catch (Exception exception) {
            throw new IllegalStateException("腾讯指数日K量能数据获取失败：" + tencentCode, exception);
        }
    }

    List<EastMoneyIndexVolumeBar> readIndexVolumeBars(JsonNode dailyRows) {
        if (dailyRows == null || !dailyRows.isArray() || dailyRows.isEmpty()) {
            return List.of();
        }
        List<EastMoneyIndexVolumeBar> bars = new ArrayList<>();
        for (JsonNode row : dailyRows) {
            if (row == null || row.size() < 6) {
                continue;
            }
            LocalDate tradeDate;
            BigDecimal volumeHands;
            try {
                tradeDate = LocalDate.parse(row.get(0).asText());
                volumeHands = decimal(row.get(5).asText());
            } catch (Exception exception) {
                continue;
            }
            if (tradeDate == null || volumeHands == null || volumeHands.signum() <= 0) {
                continue;
            }
            bars.add(new EastMoneyIndexVolumeBar(tradeDate, volumeHands));
        }
        return List.copyOf(bars);
    }

    /**
     * 上证指数 + 深证综指的今日成交额（元）合计，来自实时行情快照。
     */
    public BigDecimal fetchShSzIndexTodayAmount() {
        String url = "https://push2.eastmoney.com/api/qt/ulist.np/get"
                + "?fltt=2"
                + "&secids=" + encodeQueryValue("1.000001,0.399106")
                + "&fields=f6,f12,f13,f14";
        try {
            JsonNode diff = fetchQuoteRoot(url).path("data").path("diff");
            BigDecimal total = BigDecimal.ZERO;
            int samples = 0;
            for (JsonNode item : diffItems(diff)) {
                BigDecimal amount = decimal(item, "f6");
                if (amount != null && amount.signum() > 0) {
                    total = total.add(amount);
                    samples++;
                }
            }
            if (samples < 2) {
                throw new IllegalStateException("两市指数成交额样本不足：" + samples);
            }
            return total;
        } catch (Exception exception) {
            throw new IllegalStateException("东方财富指数成交额获取失败", exception);
        }
    }

    public List<EastMoneyFundFlowPoint> fetchFundFlowMinutes(String symbol, int limit) {
        String secId = secId(symbol);
        if (secId == null) {
            return List.of();
        }
        int safeLimit = Math.max(1, Math.min(limit, 240));
        String url = configured(
                properties == null ? null : properties.eastmoneyFundFlowMinuteUrl(),
                LiveDataProperties.DEFAULT_EASTMONEY_FUND_FLOW_MINUTE_URL
        )
                + "?ut=b2884a393a59ad64002292a3e90d46a5"
                + "&secid=" + encodeQueryValue(secId)
                + "&klt=1"
                + "&lmt=" + safeLimit
                + "&fields1=f1,f2,f3,f7"
                + "&fields2=" + FUND_FLOW_MINUTE_FIELDS;
        try {
            JsonNode klines = objectMapper.readTree(fetchBodyWithCurl(url, null, "https://quote.eastmoney.com/"))
                    .path("data")
                    .path("klines");
            if (!klines.isArray() || klines.isEmpty()) {
                return List.of();
            }
            List<EastMoneyFundFlowPoint> points = new ArrayList<>();
            for (JsonNode item : klines) {
                readFundFlowPoint(symbol, item.asText()).ifPresent(points::add);
            }
            return points;
        } catch (Exception exception) {
            throw new IllegalStateException("东方财富分钟资金流数据获取失败：" + symbol, exception);
        }
    }

    public List<EastMoneyFundFlowSnapshot> fetchFundFlowHistory(String symbol, LocalDate begin, LocalDate end) {
        if (begin == null || end == null || begin.isAfter(end)) {
            throw new IllegalArgumentException("主力资金流历史日期范围无效");
        }
        String secId = secId(symbol);
        if (secId == null) {
            return List.of();
        }
        String url = EASTMONEY_FUND_FLOW_DAY_URL
                + "?secid=" + encodeQueryValue(secId)
                + "&lmt=120"
                + "&fields1=f1,f2,f3,f7"
                + "&fields2=" + FUND_FLOW_DAY_FIELDS;
        try {
            JsonNode klines = objectMapper.readTree(fetchBodyWithCurl(url, null, "https://quote.eastmoney.com/"))
                    .path("data")
                    .path("klines");
            return readFundFlowHistory(symbol, klines, begin, end, Instant.now(), url);
        } catch (Exception exception) {
            throw new IllegalStateException("东方财富日级主力资金流历史获取失败：" + symbol, exception);
        }
    }

    List<EastMoneyFundFlowSnapshot> readFundFlowHistory(
            String symbol,
            JsonNode klines,
            LocalDate begin,
            LocalDate end,
            Instant fetchedAt,
            String sourceUrl
    ) {
        if (klines == null || !klines.isArray() || klines.isEmpty()) {
            return List.of();
        }
        Map<LocalDate, EastMoneyFundFlowSnapshot> byDate = new HashMap<>();
        for (JsonNode item : klines) {
            Optional<EastMoneyFundFlowSnapshot> parsed = item.isTextual()
                    ? readFundFlowDaySnapshot(symbol, item.asText(), fetchedAt, sourceUrl)
                    : Optional.empty();
            if (parsed.isEmpty() || parsed.get().tradeDate() == null) {
                throw new IllegalStateException("东方财富日级主力资金流存在无效行或交易日期：" + symbol);
            }
            EastMoneyFundFlowSnapshot row = parsed.get();
            if (row.tradeDate().isBefore(begin) || row.tradeDate().isAfter(end)) {
                continue;
            }
            EastMoneyFundFlowSnapshot snapshot = new EastMoneyFundFlowSnapshot(
                    row.symbol(), row.name(), row.mainNetInflow(), row.superLargeNetInflow(),
                    row.largeNetInflow(), row.mediumNetInflow(), row.smallNetInflow(),
                    row.mainNetInflowRatio(), row.superLargeNetInflowRatio(), row.largeNetInflowRatio(),
                    row.mediumNetInflowRatio(), row.smallNetInflowRatio(),
                    "东方财富主力净流入（日级）", sourceUrl, fetchedAt, row.tradeDate(), null
            );
            EastMoneyFundFlowSnapshot existing = byDate.putIfAbsent(snapshot.tradeDate(), snapshot);
            if (existing != null && !existing.equals(snapshot)) {
                throw new IllegalStateException("东方财富日级主力资金流存在同日冲突："
                        + symbol + " " + snapshot.tradeDate());
            }
        }
        return byDate.values().stream()
                .sorted(java.util.Comparator.comparing(EastMoneyFundFlowSnapshot::tradeDate))
                .toList();
    }

    private Optional<EastMoneyFundFlowSnapshot> fetchLatestFundFlowDaySnapshot(String symbol, String secId, Instant fetchedAt) {
        String url = EASTMONEY_FUND_FLOW_DAY_URL
                + "?secid=" + encodeQueryValue(secId)
                + "&lmt=1"
                + "&fields1=f1,f2,f3,f7"
                + "&fields2=" + FUND_FLOW_DAY_FIELDS;
        try {
            JsonNode klines = objectMapper.readTree(fetchBodyWithCurl(url, null, "https://quote.eastmoney.com/"))
                    .path("data")
                    .path("klines");
            if (!klines.isArray() || klines.isEmpty()) {
                return Optional.empty();
            }
            return readFundFlowDaySnapshot(symbol, klines.get(klines.size() - 1).asText(), fetchedAt, quoteUrl(symbol));
        } catch (Exception exception) {
            throw new IllegalStateException("东方财富日级资金流数据获取失败：" + symbol, exception);
        }
    }

    public String fetchCompanySurveyIndustry(String symbol) {
        String code = f10Code(symbol);
        if (code == null) {
            return null;
        }
        String url = "https://emweb.securities.eastmoney.com/PC_HSF10/CompanySurvey/PageAjax?code=" + code;
        try {
            JsonNode first = objectMapper.readTree(fetchBodyWithCurl(url, null, "https://emweb.securities.eastmoney.com/"))
                    .path("jbzl")
                    .path(0);
            return readCompanySurveyIndustry(symbol, first);
        } catch (Exception exception) {
            throw new IllegalStateException("东方财富 F10 行业数据获取失败：" + symbol, exception);
        }
    }

    String readCompanySurveyIndustry(String symbol, JsonNode first) {
        if (symbol == null || !symbol.equals(text(first, "SECURITY_CODE"))) {
            throw new IllegalStateException("东方财富 F10 行业返回的证券代码不匹配：" + symbol);
        }
        String emIndustry = text(first, "EM2016");
        if (emIndustry != null) {
            String[] parts = emIndustry.split("-");
            return normalize(parts.length >= 2 ? parts[1] : parts[parts.length - 1]);
        }
        String csrcIndustry = text(first, "INDUSTRYCSRC1");
        if (csrcIndustry != null) {
            String[] parts = csrcIndustry.split("-");
            return normalize(parts[parts.length - 1]);
        }
        return null;
    }

    public String fetchStockBoardIndustry(String symbol) {
        String secId = secId(symbol);
        if (secId == null) {
            return null;
        }
        String url = "https://91.push2.eastmoney.com/api/qt/stock/get"
                + "?secid=" + secId
                + "&fields=f57,f58,f127";
        try {
            JsonNode data = objectMapper.readTree(fetchBodyWithCurl(url, null, "https://quote.eastmoney.com/"))
                    .path("data");
            return readStockBoardIndustry(symbol, data);
        } catch (Exception exception) {
            throw new IllegalStateException("东方财富单票板块行业数据获取失败：" + symbol, exception);
        }
    }

    String readStockBoardIndustry(String symbol, JsonNode data) {
        if (symbol == null || !symbol.equals(text(data, "f57"))) {
            throw new IllegalStateException("东方财富单票板块行业返回的证券代码不匹配：" + symbol);
        }
        return normalize(text(data, "f127"));
    }

    /** 返回供应商所属板块，包含供应商提供的不同板块种类。 */
    public List<EastMoneyRelatedBoard> fetchStockRelatedBoards(String symbol) {
        if (symbol == null || !symbol.matches("\\d{6}") || secId(symbol) == null) {
            throw new IllegalArgumentException("股票代码无效");
        }
        String url = "https://push2.eastmoney.com/api/qt/slist/get?secid=" + secId(symbol)
                + "&spt=3&pi=0&pz=1000&po=1&invt=2&fltt=2&fields=f12,f14";
        try {
            JsonNode root = fetchQuoteRoot(url);
            JsonNode data = root.path("data");
            JsonNode total = data.path("total");
            JsonNode diff = data.path("diff");
            if (root.path("rc").asInt(-1) != 0 || !data.isObject()
                    || !total.isIntegralNumber() || !total.canConvertToInt() || total.asInt() < 0
                    || !(diff.isArray() || diff.isObject())) {
                throw new IllegalStateException("所属板块响应结构无效");
            }
            List<JsonNode> items = diffItems(diff);
            if (items.size() != total.asInt()) {
                throw new IllegalStateException("所属板块返回不完整：" + items.size() + "/" + total.asInt());
            }
            Map<String, EastMoneyRelatedBoard> boards = new LinkedHashMap<>();
            for (JsonNode item : items) {
                String code = text(item, "f12");
                String name = text(item, "f14");
                if (code == null || !BOARD_CODE_PATTERN.matcher(code).matches() || name == null) {
                    throw new IllegalStateException("所属板块代码或名称无效");
                }
                EastMoneyRelatedBoard board = new EastMoneyRelatedBoard(code, name);
                EastMoneyRelatedBoard previous = boards.putIfAbsent(code, board);
                if (previous != null && !previous.equals(board)) {
                    throw new IllegalStateException("所属板块重复代码的名称冲突：" + code);
                }
            }
            return List.copyOf(boards.values());
        } catch (Exception exception) {
            throw new IllegalStateException("东方财富股票所属板块获取失败：" + symbol, exception);
        }
    }

    public List<EastMoneyIndustryBoard> fetchIndustryBoards() {
        Instant now = Instant.now();
        CachedIndustryBoards cached = cachedIndustryBoards;
        if (now.isBefore(cached.expiresAt()) && !cached.boards().isEmpty()) {
            return cached.boards();
        }
        synchronized (industryBoardCacheLock) {
            cached = cachedIndustryBoards;
            if (now.isBefore(cached.expiresAt()) && !cached.boards().isEmpty()) {
                return cached.boards();
            }
            List<EastMoneyIndustryBoard> boards = fetchIndustryBoardsUncached();
            cachedIndustryBoards = new CachedIndustryBoards(boards, now.plusSeconds(INDUSTRY_BOARD_CACHE_SECONDS));
            return boards;
        }
    }

    private List<EastMoneyIndustryBoard> fetchIndustryBoardsUncached() {
        int pageSize = 100;
        int maxPages = 8;
        List<EastMoneyIndustryBoard> boards = new ArrayList<>();
        for (int pageNumber = 1; pageNumber <= maxPages; pageNumber++) {
            try {
                JsonNode root = fetchIndustryBoardPage(pageNumber, pageSize);
                List<JsonNode> items = diffItems(root.path("data").path("diff"));
                if (items.isEmpty()) {
                    break;
                }
                for (JsonNode item : items) {
                    readIndustryBoard(item).ifPresent(boards::add);
                }
                int total = root.path("data").path("total").asInt(boards.size());
                if (boards.size() >= total) {
                    break;
                }
            } catch (Exception exception) {
                throw new IllegalStateException("东方财富行业板块列表获取失败", exception);
            }
        }
        return boards.stream().distinct().toList();
    }

    public AshareQuoteSnapshot fetchIndustryBoardQuoteSnapshot(String industryName) {
        String boardCode = resolveIndustryBoardCode(industryName);
        if (boardCode == null) {
            throw new IllegalStateException("未找到行业板块：" + industryName);
        }
        return fetchBoardQuoteSnapshot(boardCode);
    }

    public AshareQuoteSnapshot fetchBoardQuoteSnapshot(String boardCode) {
        if (boardCode == null || !BOARD_CODE_PATTERN.matcher(boardCode).matches()) {
            throw new IllegalArgumentException("板块代码无效");
        }
        Map<String, EastMoneyQuote> quotes = new LinkedHashMap<>();
        Set<String> conflicts = new HashSet<>();
        int expectedCount = 0;
        boolean consistent = true;
        for (int pageNumber = 1; pageNumber <= 160; pageNumber++) {
            AshareQuotePage page = fetchIndustryBoardQuotePage(boardCode, pageNumber, MAX_QUOTE_PAGE_SIZE);
            if (page.quotes().isEmpty()) break;
            if (page.totalCount() <= 0) consistent = false;
            else if (expectedCount == 0) expectedCount = page.totalCount();
            else if (expectedCount != page.totalCount()) consistent = false;
            for (EastMoneyQuote quote : page.quotes()) {
                String symbol = quote.symbol();
                if (symbol == null || symbol.isBlank() || conflicts.contains(symbol)) continue;
                EastMoneyQuote previous = quotes.putIfAbsent(symbol, quote);
                if (previous != null && !sameExecutionQuote(previous, quote)) {
                    quotes.remove(symbol);
                    conflicts.add(symbol);
                }
            }
            if (expectedCount > 0 && quotes.size() >= expectedCount) break;
        }
        List<EastMoneyQuote> rows = List.copyOf(quotes.values());
        boolean complete = consistent && expectedCount > 0 && rows.size() == expectedCount;
        String source = "东方财富板块行情";
        if (complete && rows.stream().noneMatch(quote -> quote.latestPrice() != null
                && quote.latestPrice().signum() > 0 && quote.changePercent() != null)) {
            // 板块接口可能只返回成分代码；保留已确认的成分范围，用腾讯报价的真实时间补齐行情。
            Set<String> symbols = new java.util.LinkedHashSet<>(quotes.keySet());
            quotes.clear();
            conflicts.clear();
            for (EastMoneyQuote quote : fetchTencentQuotes(new ArrayList<>(symbols), Integer.MAX_VALUE)) {
                if (!symbols.contains(quote.symbol()) || conflicts.contains(quote.symbol())) continue;
                EastMoneyQuote previous = quotes.putIfAbsent(quote.symbol(), quote);
                if (previous != null && !sameExecutionQuote(previous, quote)) {
                    quotes.remove(quote.symbol());
                    conflicts.add(quote.symbol());
                }
            }
            rows = List.copyOf(quotes.values());
            complete = rows.size() == expectedCount;
            source = "东方财富板块成分 + 腾讯行情";
        }
        return new AshareQuoteSnapshot(rows, Integer.MAX_VALUE, expectedCount, rows.size(),
                Math.max(0, expectedCount - rows.size()), complete,
                source, rows.stream().map(EastMoneyQuote::fetchedAt).filter(Objects::nonNull)
                .max(Instant::compareTo).orElseGet(Instant::now));
    }

    AshareQuotePage fetchIndustryBoardQuotePage(String boardCode, int pageNumber, int pageSize) {
        JsonNode data = fetchQuoteRoot(industryQuotePageUrl(boardCode, pageNumber, pageSize)).path("data");
        List<EastMoneyQuote> quotes = new ArrayList<>();
        Instant fetchedAt = Instant.now();
        for (JsonNode item : diffItems(data.path("diff"))) readQuote(item, fetchedAt).ifPresent(quotes::add);
        return new AshareQuotePage(data.path("total").asInt(0), quotes);
    }

    JsonNode fetchIndustryBoardPage(int pageNumber, int pageSize) {
        String url = "https://17.push2.eastmoney.com/api/qt/clist/get"
                + "?pn=" + pageNumber
                + "&pz=" + pageSize
                + "&po=1"
                + "&np=1"
                + "&ut=bd1d9ddb04089700cf9c27f6f7426281"
                + "&fltt=2"
                + "&invt=2"
                + "&fid=f3"
                + "&fs=" + encodeQueryValue(INDUSTRY_BOARD_FILTER)
                + "&fields=" + INDUSTRY_BOARD_FIELDS;
        return fetchQuoteRoot(url);
    }

    String industryQuotePageUrl(String boardCode, int pageNumber, int pageSize) {
        return "https://29.push2.eastmoney.com/api/qt/clist/get?pn=" + pageNumber
                + "&pz=" + pageSize + "&po=1&np=1&fltt=0&invt=2&fid=f3"
                + "&fs=" + encodeQueryValue("b:" + boardCode + " f:!50") + "&fields=" + QUOTE_FIELDS;
    }

    public List<EastMoneyQuote> fetchIndustryBoardConstituents(String industryName, int limit) {
        String boardCode = resolveIndustryBoardCode(industryName);
        if (boardCode == null) {
            return List.of();
        }
        String cacheKey = boardCode + ":" + limit;
        Instant now = Instant.now();
        CachedQuotes cached = industryConstituentCache.get(cacheKey);
        if (cached != null && now.isBefore(cached.expiresAt())) {
            return cached.quotes();
        }
        int pageSize = Math.min(Math.max(limit, 50), 500);
        String url = "https://29.push2.eastmoney.com/api/qt/clist/get"
                + "?pn=1"
                + "&pz=" + pageSize
                + "&po=1"
                + "&np=1"
                + "&ut=bd1d9ddb04089700cf9c27f6f7426281"
                + "&invt=2"
                + "&fid=f6"
                + "&fs=" + encodeQueryValue("b:" + boardCode + " f:!50")
                + "&fields=" + QUOTE_FIELDS;
        try {
            JsonNode diff = fetchQuoteRoot(url).path("data").path("diff");
            List<EastMoneyQuote> quotes = new ArrayList<>();
            Instant fetchedAt = Instant.now();
            if (diff.isObject()) {
                Iterator<JsonNode> elements = diff.elements();
                while (elements.hasNext()) {
                    readQuote(elements.next(), fetchedAt).ifPresent(quotes::add);
                }
            } else if (diff.isArray()) {
                for (JsonNode item : diff) {
                    readQuote(item, fetchedAt).ifPresent(quotes::add);
                }
            }
            List<EastMoneyQuote> result = quotes.stream().limit(limit).toList();
            industryConstituentCache.put(cacheKey, new CachedQuotes(result, now.plusSeconds(INDUSTRY_CONSTITUENT_CACHE_SECONDS)));
            return result;
        } catch (Exception exception) {
            throw new IllegalStateException("东方财富行业成分股获取失败：" + industryName, exception);
        }
    }

    public List<EastMoneyKLine> fetchDailyKLines(String symbol, LocalDate begin, LocalDate end) {
        EastMoneyKLineSeries series = fetchDailyKLineSeries(symbol, begin, end);
        if (!series.complete()) {
            if ("HISTORICAL_KLINE_PARTIAL".equals(series.sourceName())) {
                throw new IncompleteKLineHistoryException("历史 K 线数据获取不完整：" + symbol + "，" + series.detail());
            }
            throw new IllegalStateException("历史 K 线数据获取不完整：" + symbol + "，" + series.detail());
        }
        return series.rows();
    }

    public List<EastMoneyKLine> enrichDailyKLineTurnover(
            String symbol,
            LocalDate begin,
            LocalDate end,
            List<EastMoneyKLine> canonicalRows
    ) {
        List<EastMoneyKLine> safeRows = canonicalRows == null ? List.of() : canonicalRows;
        long covered = safeRows.stream().filter(row -> row.turnoverRate() != null).count();
        if (!safeRows.isEmpty() && covered * 100L >= safeRows.size() * 95L) {
            return safeRows;
        }
        ensureNotInterrupted();
        // This auxiliary source must not make every stock repeat a known transport failure.
        // Missing turnover remains missing; the existing chip-data quality gate still applies.
        if (System.currentTimeMillis() < turnoverSupplementRetryAfterMillis) {
            return safeRows;
        }
        try {
            EastMoneyKLineFetch supplement = fetchEastMoneyDailyKLines(symbol, begin, end);
            if (!supplement.complete() || supplement.rows().isEmpty()) {
                return safeRows;
            }
            List<EastMoneyKLine> merged = mergeTurnoverRates(safeRows, supplement.rows());
            recordKlineHistory(merged, "腾讯前复权日线+东方财富换手率");
            return merged;
        } catch (RuntimeException exception) {
            ensureNotInterrupted();
            if (exception instanceof CancellationException) throw exception;
            turnoverSupplementRetryAfterMillis = System.currentTimeMillis() + TURNOVER_SUPPLEMENT_COOLDOWN_MILLIS;
            logger.warn("东方财富换手率补齐失败，暂停该辅助请求5分钟，保留原 K 线及缺失字段：{}，{}",
                    symbol, rootMessage(exception));
            return safeRows;
        }
    }

    public List<EastMoneyKLine> enrichDailyKLineTradingMetrics(
            String symbol,
            LocalDate begin,
            LocalDate end,
            List<EastMoneyKLine> canonicalRows
    ) {
        List<EastMoneyKLine> safeRows = canonicalRows == null ? List.of() : canonicalRows;
        boolean missingMetrics = safeRows.stream()
                .anyMatch(row -> row != null && (row.amount() == null || row.turnoverRate() == null));
        if (!missingMetrics) {
            return safeRows;
        }
        try {
            EastMoneyKLineFetch supplement = fetchEastMoneyDailyKLines(symbol, begin, end);
            if (!supplement.complete() || supplement.rows().isEmpty()) {
                return safeRows;
            }
            List<EastMoneyKLine> merged = mergeDailyTradingMetrics(safeRows, supplement.rows());
            recordKlineHistory(merged, "原始前复权日线+东方财富成交额及换手率");
            return merged;
        } catch (RuntimeException exception) {
            logger.warn("东方财富成交额及换手率补齐失败，保留原 K 线及缺失字段：{}", symbol, exception);
            return safeRows;
        }
    }

    static List<EastMoneyKLine> mergeDailyTradingMetrics(
            List<EastMoneyKLine> canonicalRows,
            List<EastMoneyKLine> metricRows
    ) {
        List<EastMoneyKLine> safeCanonical = canonicalRows == null ? List.of() : canonicalRows;
        List<EastMoneyKLine> safeMetrics = metricRows == null ? List.of() : metricRows;
        Map<String, Map<LocalDate, EastMoneyKLine>> bySymbolAndDate = new HashMap<>();
        for (EastMoneyKLine row : safeMetrics) {
            if (row == null || row.symbol() == null || row.tradeDate() == null) {
                continue;
            }
            bySymbolAndDate.computeIfAbsent(row.symbol(), ignored -> new HashMap<>())
                    .put(row.tradeDate(), row);
        }
        return safeCanonical.stream().map(row -> {
            if (row == null || (row.amount() != null && row.turnoverRate() != null)) {
                return row;
            }
            Map<LocalDate, EastMoneyKLine> byDate = bySymbolAndDate.get(row.symbol());
            EastMoneyKLine supplement = byDate == null ? null : byDate.get(row.tradeDate());
            if (supplement == null) {
                return row;
            }
            return new EastMoneyKLine(
                    row.symbol(), row.tradeDate(), row.open(), row.close(), row.high(), row.low(), row.volume(),
                    row.amount() == null ? supplement.amount() : row.amount(),
                    row.turnoverRate() == null ? supplement.turnoverRate() : row.turnoverRate()
            );
        }).toList();
    }

    static List<EastMoneyKLine> mergeTurnoverRates(
            List<EastMoneyKLine> canonicalRows,
            List<EastMoneyKLine> turnoverRows
    ) {
        List<EastMoneyKLine> safeCanonical = canonicalRows == null ? List.of() : canonicalRows;
        List<EastMoneyKLine> safeTurnover = turnoverRows == null ? List.of() : turnoverRows;
        if (safeCanonical.isEmpty()) {
            return safeTurnover;
        }
        Map<LocalDate, BigDecimal> turnoverByDate = safeTurnover.stream()
                .filter(row -> row != null && row.tradeDate() != null && row.turnoverRate() != null)
                .collect(java.util.stream.Collectors.toMap(
                        EastMoneyKLine::tradeDate,
                        EastMoneyKLine::turnoverRate,
                        (left, right) -> right
                ));
        return safeCanonical.stream()
                .map(row -> row == null || row.turnoverRate() != null
                        ? row
                        : new EastMoneyKLine(
                        row.symbol(), row.tradeDate(), row.open(), row.close(), row.high(), row.low(),
                        row.volume(), row.amount(), turnoverByDate.get(row.tradeDate())
                ))
                .toList();
    }

    public EastMoneyKLineSeries fetchDailyKLineSeries(String symbol, LocalDate begin, LocalDate end) {
        TencentKLineFetch tencent = null;
        Exception tencentFailure = null;
        try {
            tencent = fetchTencentDailyKLines(symbol, begin, end);
            if (tencent.complete() && !tencent.rows().isEmpty()) {
                recordKlineHistory(tencent.rows(), "腾讯前复权日线");
                return new EastMoneyKLineSeries(
                        tencent.rows(), "TENCENT_QFQ_DAILY", true, tencent.detail());
            }
        } catch (CancellationException exception) {
            throw exception;
        } catch (Exception exception) {
            ensureNotInterrupted();
            tencentFailure = exception;
        }

        EastMoneyKLineFetch eastMoney = null;
        Exception eastMoneyFailure = null;
        try {
            HistoryFailure recentFailure = eastMoneyHistoryFailure;
            if (recentFailure != null && recentFailure.coolingDown()) throw recentFailure.cause();
            eastMoney = fetchEastMoneyDailyKLines(symbol, begin, end);
            if (eastMoney.complete() && !eastMoney.rows().isEmpty()) {
                recordKlineHistory(eastMoney.rows(), "东方财富前复权日线");
                return new EastMoneyKLineSeries(
                        eastMoney.rows(), "EAST_MONEY_QFQ_DAILY", true, eastMoney.detail());
            }
        } catch (CancellationException exception) {
            throw exception;
        } catch (Exception exception) {
            ensureNotInterrupted();
            eastMoneyFailure = exception;
        }

        EastMoneyKLineSeries sina = null;
        Exception sinaFailure = null;
        try {
            sina = fetchSinaDailyKLines(symbol, begin, end);
            if (sina.complete() && !sina.rows().isEmpty()) {
                recordKlineHistory(sina.rows(), "新浪前复权日线（当日由已核验实时行情更新）");
                return sina;
            }
        } catch (CancellationException exception) {
            throw exception;
        } catch (Exception exception) {
            ensureNotInterrupted();
            sinaFailure = exception;
        }
        String eastMoneyDetail = eastMoney == null
                ? (eastMoneyFailure == null ? "不可用" : rootMessage(eastMoneyFailure)) : eastMoney.detail();
        String sinaDetail = sina == null
                ? (sinaFailure == null ? "不可用" : rootMessage(sinaFailure)) : sina.detail();

        boolean singleStockGap = sina != null && (!sina.rows().isEmpty() || !supportsSinaDaily(symbol));
        if (tencentFailure instanceof HistorySourceAccessBlockedException && !singleStockGap) {
            HistorySourceAccessBlockedException blocked = new HistorySourceAccessBlockedException(
                    "腾讯历史行情返回访问验证页面；东方财富：" + eastMoneyDetail
                            + "；新浪：" + sinaDetail + "；无法继续日线复核");
            blocked.addSuppressed(tencentFailure);
            if (eastMoneyFailure != null) blocked.addSuppressed(eastMoneyFailure);
            if (sinaFailure != null) blocked.addSuppressed(sinaFailure);
            throw blocked;
        }

        if (tencent != null || eastMoney != null || singleStockGap) {
            List<EastMoneyKLine> partialRows = tencent != null && !tencent.rows().isEmpty()
                    ? tencent.rows()
                    : eastMoney != null && !eastMoney.rows().isEmpty() ? eastMoney.rows()
                    : sina == null ? List.of() : sina.rows();
            String tencentDetail = tencent == null
                    ? "腾讯历史行情不可用"
                    : "腾讯：" + tencent.detail();
            return new EastMoneyKLineSeries(
                    partialRows, "HISTORICAL_KLINE_PARTIAL", false,
                    tencentDetail + "；东方财富：" + eastMoneyDetail + "；新浪：" + sinaDetail + "；拒绝使用部分数据");
        }

        Throwable failure = eastMoneyFailure != null ? eastMoneyFailure : tencentFailure;
        String detail = failure == null ? "历史行情源未返回可用数据" : rootMessage(failure);
        return new EastMoneyKLineSeries(List.of(), "HISTORICAL_KLINE_UNAVAILABLE", false,
                detail + "；新浪：" + sinaDetail);
    }

    private EastMoneyKLineSeries fetchSinaDailyKLines(String symbol, LocalDate begin, LocalDate end) {
        if (!supportsSinaDaily(symbol)) {
            return new EastMoneyKLineSeries(List.of(), "SINA_QFQ_DAILY", false, "新浪日线备用源不支持该证券类型");
        }
        ensureNotInterrupted();
        String code = tencentCode(symbol);
        String daily = fetchBodyWithCurl(
                "https://money.finance.sina.com.cn/quotes_service/api/json_v2.php/CN_MarketData.getKLineData"
                        + "?symbol=" + code + "&scale=240&ma=no&datalen=1023", null, "https://finance.sina.com.cn/");
        String factors = fetchBodyWithCurl(
                "https://finance.sina.com.cn/realstock/company/" + code + "/qfq.js", null, "https://finance.sina.com.cn/");
        EastMoneyQuote currentQuote = null;
        if (end.equals(LocalDate.now(CHINA_MARKET_ZONE))) {
            currentQuote = fetchTencentQuotes(List.of(symbol), 1).stream()
                    .filter(quote -> symbol.equals(quote.symbol())).findFirst().orElse(null);
        }
        ensureNotInterrupted();
        return SinaDailyKLineParser.parse(symbol, daily, factors, begin, end,
                currentQuote, LocalDateTime.now(CHINA_MARKET_ZONE));
    }

    private boolean supportsSinaDaily(String symbol) {
        return symbol != null && symbol.matches("(?:[03648]\\d{5}|92\\d{4})") && !symbol.startsWith("689");
    }

    private void recordKlineHistory(List<EastMoneyKLine> rows, String sourceName) {
        if (klineHistoryRecorder != null) {
            try {
                klineHistoryRecorder.record(rows, sourceName);
            } catch (RuntimeException exception) {
                logger.warn("K 线历史归档失败，不中断实时数据返回：{}", exception.getMessage());
            }
        }
    }

    private EastMoneyKLineFetch fetchEastMoneyDailyKLines(String symbol, LocalDate begin, LocalDate end) {
        String secId = secId(symbol);
        if (secId == null) {
            return new EastMoneyKLineFetch(List.of(), false, "股票代码无法映射到行情市场");
        }
        String url = "https://push2his.eastmoney.com/api/qt/stock/kline/get"
                + "?secid=" + secId
                + "&fields1=f1,f2,f3,f4,f5,f6"
                + "&fields2=f51,f52,f53,f54,f55,f56,f57,f58,f59,f60,f61"
                + "&klt=101"
                + "&fqt=1"
                + "&beg=" + dateParam(begin)
                + "&end=" + dateParam(end);
        try {
            String body;
            try {
                body = fetchBodyWithCurl(url, null, "https://quote.eastmoney.com/");
            } catch (CancellationException cancelled) {
                throw cancelled;
            } catch (RuntimeException transportFailure) {
                ensureNotInterrupted();
                eastMoneyHistoryFailure = new HistoryFailure(transportFailure,
                        System.currentTimeMillis() + HISTORY_SOURCE_COOLDOWN_MILLIS);
                throw transportFailure;
            }
            JsonNode klines = objectMapper.readTree(body)
                    .path("data")
                    .path("klines");
            if (!klines.isArray() || klines.isEmpty()) {
                return new EastMoneyKLineFetch(List.of(), false, "响应没有历史行情行");
            }
            Map<LocalDate, EastMoneyKLine> byDate = new HashMap<>();
            int parsedRows = 0;
            int duplicateRows = 0;
            for (JsonNode item : klines) {
                Optional<EastMoneyKLine> parsed = readKLine(symbol, item.asText());
                if (parsed.isEmpty()) {
                    continue;
                }
                parsedRows++;
                if (byDate.put(parsed.get().tradeDate(), parsed.get()) != null) {
                    duplicateRows++;
                }
            }
            List<EastMoneyKLine> items = byDate.values().stream()
                    .sorted(java.util.Comparator.comparing(EastMoneyKLine::tradeDate))
                    .toList();
            KLineSeriesIntegrity.Result integrity = KLineSeriesIntegrity.assess(
                    items, klines.size(), parsedRows, duplicateRows, 1, 1, begin, end);
            return new EastMoneyKLineFetch(items, integrity.complete(), integrity.detail());
        } catch (CancellationException exception) {
            throw exception;
        } catch (Exception exception) {
            ensureNotInterrupted();
            throw new IllegalStateException("东方财富历史 K 线数据获取失败：" + symbol, exception);
        }
    }

    private String resolveIndustryBoardCode(String industryName) {
        String normalizedIndustry = normalizeIndustry(industryName);
        if (normalizedIndustry == null) {
            return null;
        }
        if (normalizedIndustry.matches("BK\\d+")) {
            return normalizedIndustry;
        }
        return fetchIndustryBoards().stream()
                .map(board -> new IndustryMatch(board, industryMatchScore(normalizedIndustry, board.name())))
                .filter(match -> match.score() > 0)
                .sorted(java.util.Comparator.comparing(IndustryMatch::score).reversed()
                        .thenComparing(match -> match.board().name().length()))
                .map(match -> match.board().code())
                .findFirst()
                .orElse(null);
    }

    private int industryMatchScore(String normalizedIndustry, String boardName) {
        String normalizedBoard = normalizeIndustry(boardName);
        if (normalizedBoard == null) {
            return 0;
        }
        if (normalizedIndustry.equals(normalizedBoard)) {
            return 100;
        }
        String compactIndustry = compactIndustryName(normalizedIndustry);
        String compactBoard = compactIndustryName(normalizedBoard);
        if (compactIndustry.equals(compactBoard)) {
            return 95;
        }
        if (compactBoard.contains(compactIndustry) || compactIndustry.contains(compactBoard)) {
            return 70 - Math.abs(compactBoard.length() - compactIndustry.length());
        }
        return 0;
    }

    private String compactIndustryName(String value) {
        return value.replace("行业", "")
                .replace("板块", "")
                .replace("Ⅱ", "")
                .replace("Ⅲ", "")
                .replace("II", "")
                .replace("III", "")
                .trim();
    }

    private Optional<EastMoneyIndustryBoard> readIndustryBoard(JsonNode item) {
        String code = text(item, "f12");
        String name = text(item, "f14");
        if (code == null || name == null || !code.startsWith("BK")) {
            return Optional.empty();
        }
        return Optional.of(new EastMoneyIndustryBoard(code, name));
    }

    private TencentKLineFetch fetchTencentDailyKLines(String symbol, LocalDate begin, LocalDate end) {
        String code = tencentCode(symbol);
        if (code == null) {
            return new TencentKLineFetch(List.of(), 0, 0, false, "股票代码无法映射到行情市场");
        }
        ensureNotInterrupted();
        HistoryFailure recentFailure = tencentHistoryFailure;
        if (recentFailure != null && recentFailure.coolingDown()) throw recentFailure.cause();
        Map<LocalDate, EastMoneyKLine> byDate = new HashMap<>();
        int requestedSlices = 0;
        int successfulSlices = 0;
        int responseRows = 0;
        int parsedRows = 0;
        int duplicateRows = 0;
        int excludedRows = 0;
        Exception lastSliceFailure = null;
        LocalDate today = LocalDate.now(CHINA_MARKET_ZONE);
        LocalDate cursor = begin;
        while (!cursor.isAfter(end)) {
            requestedSlices++;
            LocalDate sliceEnd = begin.plusDays(499).isBefore(end)
                    ? cursor.plusYears(1).minusDays(1)
                    : end;
            if (sliceEnd.isAfter(end)) {
                sliceEnd = end;
            }
            // Tencent's fixed-end history omits the current daily bar, even after the close.
            boolean currentLastSlice = sliceEnd.equals(end) && sliceEnd.equals(today);
            String url = "https://web.ifzq.gtimg.cn/appstock/app/fqkline/get"
                    + "?param=" + code
                    + ",day,"
                    + cursor
                    + ","
                    + (currentLastSlice ? "" : sliceEnd)
                    + ",500,qfq";
            try {
                String body = fetchBodyWithCurl(url, null, "https://gu.qq.com/");
                if (body.stripLeading().startsWith("<") && body.contains("waf.tencent.com/501page.html")) {
                    HistorySourceAccessBlockedException blocked =
                            new HistorySourceAccessBlockedException("腾讯历史行情返回访问验证页面");
                    tencentHistoryFailure = new HistoryFailure(blocked,
                            System.currentTimeMillis() + HISTORY_SOURCE_COOLDOWN_MILLIS);
                    throw blocked;
                }
                JsonNode rows = objectMapper.readTree(body)
                        .path("data")
                        .path(code);
                JsonNode dailyRows = rows.path("qfqday");
                if (!dailyRows.isArray() || dailyRows.isEmpty()) {
                    dailyRows = rows.path("day");
                }
                if (dailyRows.isArray() && !dailyRows.isEmpty()) {
                    int parsedInSlice = 0;
                    int duplicateRowsInSlice = 0;
                    Map<LocalDate, EastMoneyKLine> sliceByDate = new HashMap<>();
                    responseRows += dailyRows.size();
                    for (JsonNode row : dailyRows) {
                        Optional<EastMoneyKLine> parsed = readTencentKLine(symbol, row);
                        if (parsed.isEmpty()) {
                            continue;
                        }
                        parsedRows++;
                        parsedInSlice++;
                        if (sliceByDate.put(parsed.get().tradeDate(), parsed.get()) != null) {
                            duplicateRowsInSlice++;
                        }
                    }
                    List<EastMoneyKLine> sliceItems = new ArrayList<>();
                    boolean excludedRowsValid = true;
                    for (EastMoneyKLine item : sliceByDate.values()) {
                        if (currentLastSlice && (item.tradeDate().isBefore(cursor) || item.tradeDate().isAfter(sliceEnd))) {
                            excludedRows++;
                            // Cropping must not conceal invalid OHLC; raw parse/duplicate counts also remain intact.
                            excludedRowsValid &= KLineSeriesIntegrity.assess(List.of(item), 1, 1, 0, 1, 1,
                                    item.tradeDate(), item.tradeDate()).complete();
                            continue;
                        }
                        sliceItems.add(item);
                        if (byDate.put(item.tradeDate(), item) != null) duplicateRows++;
                    }
                    sliceItems = sliceItems.stream()
                            .sorted(java.util.Comparator.comparing(EastMoneyKLine::tradeDate))
                            .toList();
                    KLineSeriesIntegrity.Result sliceIntegrity = KLineSeriesIntegrity.assess(
                            sliceItems,
                            dailyRows.size(),
                            parsedInSlice,
                            duplicateRowsInSlice,
                            1,
                            1,
                            cursor,
                            sliceEnd);
                    if (excludedRowsValid && sliceIntegrity.complete()) {
                        successfulSlices++;
                    }
                }
            } catch (HistorySourceAccessBlockedException | CancellationException exception) {
                throw exception;
            } catch (Exception exception) {
                ensureNotInterrupted();
                lastSliceFailure = exception;
                logger.warn("腾讯历史 K 线分片获取失败：{} {}~{}，原因：{}",
                        symbol, cursor, sliceEnd, rootMessage(exception));
            }
            cursor = sliceEnd.plusDays(1);
        }
        if (byDate.isEmpty() && lastSliceFailure != null) {
            throw new IllegalStateException("腾讯历史 K 线数据获取失败：" + symbol, lastSliceFailure);
        }
        List<EastMoneyKLine> items = byDate.values().stream()
                .sorted(java.util.Comparator.comparing(EastMoneyKLine::tradeDate))
                .toList();
        KLineSeriesIntegrity.Result integrity = KLineSeriesIntegrity.assess(
                items, responseRows, parsedRows, duplicateRows,
                requestedSlices, successfulSlices, begin, end);
        return new TencentKLineFetch(
                items, requestedSlices, successfulSlices, integrity.complete(), integrity.detail()
                        + (excludedRows == 0 ? "" : "；当前日末分片已排除 " + excludedRows + " 行区间外数据"));
    }

    private record TencentKLineFetch(
            List<EastMoneyKLine> rows,
            int requestedSlices,
            int successfulSlices,
            boolean complete,
            String detail
    ) {
    }

    private record EastMoneyKLineFetch(
            List<EastMoneyKLine> rows,
            boolean complete,
            String detail
    ) {
    }

    private record HistoryFailure(RuntimeException cause, long retryAfterMillis) {
        boolean coolingDown() { return System.currentTimeMillis() < retryAfterMillis; }
    }

    JsonNode fetchQuoteRoot(String url) {
        Exception lastException = null;
        for (int attempt = 1; attempt <= EASTMONEY_ATTEMPTS; attempt++) {
            try {
                String body = fetchBodyWithCurl(url, lastException, "https://quote.eastmoney.com/");
                String trimmedBody = body == null ? "" : body.trim();
                if (!trimmedBody.startsWith("{")) {
                    lastException = new IllegalStateException("东方财富行情返回非 JSON 内容：" + sampleBody(trimmedBody));
                    continue;
                }
                JsonNode root = objectMapper.readTree(trimmedBody);
                JsonNode diff = root.path("data").path("diff");
                if (root.path("rc").asInt(-1) == 0 && (diff.isArray() || diff.isObject())) {
                    return root;
                }
                lastException = new IllegalStateException("东方财富行情 JSON 结构异常：" + sampleBody(trimmedBody));
            } catch (Exception exception) {
                lastException = exception;
            }
            quietSleep(250L * attempt);
        }
        throw new IllegalStateException("东方财富行情数据获取失败", lastException);
    }

    private String fetchBody(String url) {
        List<String> candidateUrls = remoteCandidateUrls(url);
        Exception restClientException = null;
        for (String candidateUrl : candidateUrls) {
            ensureNotInterrupted();
            throttleRemote(candidateUrl);
            ensureNotInterrupted();
            try {
                return restClient.get().uri(URI.create(candidateUrl)).retrieve().body(String.class);
            } catch (Exception exception) {
                ensureNotInterrupted();
                if (exception instanceof CancellationException cancelled) throw cancelled;
                if (restClientException == null) {
                    restClientException = exception;
                } else {
                    restClientException.addSuppressed(exception);
                }
            }
        }
        return fetchBodyWithCurl(url, restClientException, null);
    }

    private String fetchTencentBody(String url) {
        return fetchTencentBody(url, 1);
    }

    private String fetchTencentBody(String url, int attempts) {
        Exception lastException = null;
        for (int attempt = 1; attempt <= Math.max(1, attempts); attempt++) {
            try {
                byte[] body = fetchBytesWithCurl(url, lastException, "https://gu.qq.com/", 4, 8, 10, 0);
                String decodedBody = new String(body, GB18030);
                if (decodedBody.contains("=\"")) {
                    return decodedBody;
                }
                lastException = new IllegalStateException("腾讯行情返回结构异常：" + sampleBody(decodedBody));
            } catch (Exception exception) {
                if (exception instanceof CancellationException cancelled) throw cancelled;
                ensureNotInterrupted();
                lastException = exception;
            }
        }
        throw new IllegalStateException("腾讯行情数据获取失败", lastException);
    }

    String fetchBodyWithCurl(String url, Exception restClientException, String referer) {
        return new String(fetchBytesWithCurl(url, restClientException, referer), StandardCharsets.UTF_8);
    }

    private byte[] fetchBytesWithCurl(String url, Exception restClientException, String referer) {
        return fetchBytesWithCurl(url, restClientException, referer, 5, 9, 11, 0);
    }

    private byte[] fetchBytesWithCurl(
            String url,
            Exception restClientException,
            String referer,
            int connectTimeoutSeconds,
            int maxTimeSeconds,
            int processWaitSeconds,
            int retryCount
    ) {
        List<String> candidateUrls = remoteCandidateUrls(url);
        List<Exception> failures = new ArrayList<>();
        int attempts = remoteAttempts(url);
        for (int attempt = 1; attempt <= attempts; attempt++) {
            for (String candidateUrl : rotate(candidateUrls, attempt - 1)) {
                ensureNotInterrupted();
                try {
                    return fetchBytesOnceWithCurl(
                            candidateUrl,
                            restClientException,
                            referer,
                            connectTimeoutSeconds,
                            maxTimeSeconds,
                            processWaitSeconds,
                            retryCount
                    );
                } catch (Exception exception) {
                    ensureNotInterrupted();
                    if (exception instanceof CancellationException cancelled) throw cancelled;
                    failures.add(exception);
                }
                quietSleep(180L * attempt);
            }
        }
        IllegalStateException aggregate = new IllegalStateException(
                "远程数据获取失败，已轮询 " + candidateUrls.size()
                        + " 个地址、尝试 " + attempts
                        + " 轮：" + failureSummary(failures),
                failures.isEmpty() ? restClientException : failures.get(failures.size() - 1)
        );
        if (restClientException != null) {
            aggregate.addSuppressed(restClientException);
        }
        failures.forEach(aggregate::addSuppressed);
        throw aggregate;
    }

    private byte[] fetchBytesOnceWithCurl(
            String url,
            Exception restClientException,
            String referer,
            int connectTimeoutSeconds,
            int maxTimeSeconds,
            int processWaitSeconds,
            int retryCount
    ) {
        Process process = null;
        ExecutorService streamReaders = null;
        try {
            ensureNotInterrupted();
            throttleRemote(url);
            ensureNotInterrupted();
            List<String> command = new ArrayList<>(List.of(
                    "curl",
                    "-L",
                    "--compressed",
                    "-sS",
                    "--ipv4",
                    "--http1.1",
                    "--retry",
                    String.valueOf(Math.max(0, retryCount)),
                    "--retry-delay",
                    "1",
                    "--retry-all-errors",
                    "--connect-timeout",
                    String.valueOf(Math.max(1, connectTimeoutSeconds)),
                    "--max-time",
                    String.valueOf(Math.max(1, maxTimeSeconds)),
                    "-H",
                    "User-Agent: Mozilla/5.0 AI-Stock-Research/0.1",
                    "-H",
                    "Accept: application/json,text/plain,*/*"
            ));
            if (referer != null) {
                command.add("-H");
                command.add("Referer: " + referer);
            }
            command.add(url);
            process = new ProcessBuilder(command).start();
            Process runningProcess = process;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Math.max(2, processWaitSeconds));
            // Drain both pipes while curl runs; a full stdout/stderr pipe otherwise blocks its exit.
            streamReaders = Executors.newFixedThreadPool(2, task -> {
                Thread thread = new Thread(task, "market-curl-stream");
                thread.setDaemon(true);
                return thread;
            });
            Future<byte[]> stdoutRead = streamReaders.submit(() -> {
                try (var stream = runningProcess.getInputStream()) { return stream.readAllBytes(); }
            });
            Future<byte[]> stderrRead = streamReaders.submit(() -> {
                try (var stream = runningProcess.getErrorStream()) { return stream.readAllBytes(); }
            });
            boolean completed = process.waitFor(Math.max(1L, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            if (!completed) {
                process.destroyForcibly();
                throw new IllegalStateException("curl 请求超时：" + hostLabel(url), restClientException);
            }
            byte[] stdout = stdoutRead.get(Math.max(1L, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            String stderr = new String(stderrRead.get(Math.max(1L, deadline - System.nanoTime()), TimeUnit.NANOSECONDS),
                    StandardCharsets.UTF_8);
            if (process.exitValue() != 0) {
                throw new IllegalStateException("curl 请求失败：" + hostLabel(url) + "，" + stderr, restClientException);
            }
            return stdout;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new CancellationException("行情请求已取消");
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (Exception curlException) {
            if (restClientException != null) {
                curlException.addSuppressed(restClientException);
            }
            throw new IllegalStateException("curl 执行失败：" + hostLabel(url), curlException);
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
            if (streamReaders != null) streamReaders.shutdownNow();
        }
    }

    private static void ensureNotInterrupted() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException("行情请求已取消");
    }

    List<String> remoteCandidateUrls(String url) {
        if (url == null || url.isBlank()) {
            return List.of();
        }
        LinkedHashMap<String, String> urls = new LinkedHashMap<>();
        String host = host(url);
        if (host == null) {
            return List.of(url);
        }
        if ("web.ifzq.gtimg.cn".equals(host)
                && url.contains("/appstock/app/fqkline/get")) {
            String proxyUrl = url.replace(
                    "https://web.ifzq.gtimg.cn/appstock/app/fqkline/get",
                    "https://proxy.finance.qq.com/ifzqgtimg/appstock/app/fqkline/get");
            urls.put(url, url);
            urls.put(proxyUrl, proxyUrl);
            return new ArrayList<>(urls.values());
        }
        if (isPush2Host(host)) {
            for (String fallbackHost : EASTMONEY_PUSH2_HOSTS) {
                if (fallbackHost.equals(host)) {
                    urls.putIfAbsent(url, url);
                } else {
                    replaceHost(url, fallbackHost).ifPresent(candidate -> urls.putIfAbsent(candidate, candidate));
                }
            }
            urls.putIfAbsent(url, url);
            return new ArrayList<>(urls.values());
        }
        urls.put(url, url);
        return new ArrayList<>(urls.values());
    }

    private List<String> rotate(List<String> values, int offset) {
        if (values.isEmpty()) {
            return values;
        }
        int safeOffset = Math.floorMod(offset, values.size());
        List<String> rotated = new ArrayList<>(values.size());
        rotated.addAll(values.subList(safeOffset, values.size()));
        rotated.addAll(values.subList(0, safeOffset));
        return rotated;
    }

    private int remoteAttempts(String url) {
        if (url == null) {
            return 1;
        }
        if (url.contains("eastmoney.com")) {
            return EASTMONEY_REMOTE_ATTEMPTS;
        }
        if (url.contains("cninfo.com.cn")) {
            return GENERIC_REMOTE_ATTEMPTS;
        }
        return 1;
    }

    private boolean isPush2Host(String host) {
        return "push2.eastmoney.com".equals(host)
                || "push2delay.eastmoney.com".equals(host)
                || host.matches("\\d+\\.push2\\.eastmoney\\.com");
    }

    private Optional<String> replaceHost(String url, String newHost) {
        String currentHost = host(url);
        if (currentHost == null || currentHost.equals(newHost)) {
            return Optional.empty();
        }
        String marker = "://" + currentHost;
        int index = url.indexOf(marker);
        if (index < 0) {
            return Optional.empty();
        }
        return Optional.of(url.substring(0, index + 3) + newHost + url.substring(index + marker.length()));
    }

    private String host(String url) {
        try {
            return URI.create(url).getHost();
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private String hostLabel(String url) {
        String host = host(url);
        return host == null ? "unknown-host" : host;
    }

    private String failureSummary(List<Exception> failures) {
        if (failures.isEmpty()) {
            return "无详细错误";
        }
        return failures.stream()
                .map(this::rootMessage)
                .distinct()
                .limit(3)
                .collect(java.util.stream.Collectors.joining("；"));
    }

    private void throttleRemote(String url) {
        if (url == null) {
            return;
        }
        if (url.contains("eastmoney.com")) {
            try {
                eastMoneyRequestLock.lockInterruptibly();
                try {
                    long now = System.currentTimeMillis();
                    long waitMillis = EASTMONEY_MIN_INTERVAL_MILLIS - (now - lastEastMoneyRequestMillis);
                    if (waitMillis > 0) {
                        Thread.sleep(waitMillis);
                    }
                    lastEastMoneyRequestMillis = System.currentTimeMillis();
                } finally {
                    eastMoneyRequestLock.unlock();
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new CancellationException("行情请求已取消");
            }
            return;
        }
        if (url.contains("/appstock/app/fqkline/get")) {
            synchronized (tencentHistoryRequestLock) {
                long now = System.currentTimeMillis();
                long waitMillis = TENCENT_HISTORY_MIN_INTERVAL_MILLIS
                        - (now - lastTencentHistoryRequestMillis);
                if (waitMillis > 0) {
                    quietSleep(waitMillis);
                }
                lastTencentHistoryRequestMillis = System.currentTimeMillis();
            }
            return;
        }
        if (url.contains("sina.com.cn")
                && (url.contains("CN_MarketData.getKLineData") || url.endsWith("/qfq.js"))) {
            try {
                sinaHistoryRequestLock.lockInterruptibly();
                try {
                    long waitMillis = SINA_HISTORY_MIN_INTERVAL_MILLIS
                            - (System.currentTimeMillis() - lastSinaHistoryRequestMillis);
                    if (waitMillis > 0) Thread.sleep(waitMillis);
                    lastSinaHistoryRequestMillis = System.currentTimeMillis();
                } finally {
                    sinaHistoryRequestLock.unlock();
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new CancellationException("行情请求已取消");
            }
        }
    }

    private void quietSleep(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    public Map<String, EastMoneyAnnualIndicator> fetchAnnualIndicators(int dataYear, int pageSize) {
        String dataType = dataYear + "年 年报";
        String filter = "(DATAYEAR=\"" + dataYear + "\")(DATATYPE=\"" + dataType + "\")";
        int requestPageSize = Math.min(Math.max(pageSize, 1), 500);
        int maxPages = Math.max(1, (int) Math.ceil(pageSize / (double) requestPageSize));
        try {
            Map<String, EastMoneyAnnualIndicator> indicators = new HashMap<>();
            for (int pageNumber = 1; pageNumber <= maxPages; pageNumber++) {
                String url = properties.eastmoneyFinancialUrl()
                        + "?sortColumns=SECURITY_CODE"
                        + "&sortTypes=1"
                        + "&pageSize=" + requestPageSize
                        + "&pageNumber=" + pageNumber
                        + "&reportName=RPT_LICO_FN_CPD"
                        + "&columns=" + FINANCIAL_COLUMNS
                        + "&filter=" + encodeFilter(filter);
                String body = fetchBody(url);
                JsonNode result = objectMapper.readTree(body).path("result");
                JsonNode data = result.path("data");
                if (!data.isArray() || data.isEmpty()) {
                    break;
                }
                for (JsonNode item : data) {
                    readAnnualIndicator(item).ifPresent(indicator -> indicators.put(indicator.symbol(), indicator));
                    if (indicators.size() >= pageSize) {
                        return indicators;
                    }
                }
                int pages = result.path("pages").asInt(maxPages);
                if (pageNumber >= pages) {
                    break;
                }
            }
            return indicators;
        } catch (Exception exception) {
            throw new IllegalStateException("东方财富年报指标数据获取失败", exception);
        }
    }

    public List<EastMoneyAnnualIndicator> fetchAnnualIndicatorHistory(String symbol, int limit) {
        int requestLimit = Math.min(Math.max(limit * 4, 12), 80);
        String filter = "(SECURITY_CODE=\"" + symbol + "\")";
        try {
            String url = properties.eastmoneyFinancialUrl()
                    + "?sortColumns=REPORTDATE"
                    + "&sortTypes=-1"
                    + "&pageSize=" + requestLimit
                    + "&pageNumber=1"
                    + "&reportName=RPT_LICO_FN_CPD"
                    + "&columns=" + FINANCIAL_COLUMNS
                    + "&filter=" + encodeFilter(filter);
            String body = fetchBody(url);
            JsonNode data = objectMapper.readTree(body).path("result").path("data");
            if (!data.isArray() || data.isEmpty()) {
                return List.of();
            }
            List<EastMoneyAnnualIndicator> history = new ArrayList<>();
            for (JsonNode item : data) {
                readAnnualIndicator(item)
                        .filter(indicator -> indicator.dataType() != null && indicator.dataType().contains("年报"))
                        .filter(indicator -> isYearEndReportDate(indicator.reportDate()))
                        .ifPresent(history::add);
                if (history.size() >= limit) {
                    return history;
                }
            }
            return history;
        } catch (Exception exception) {
            throw new IllegalStateException("东方财富历史年报指标数据获取失败：" + symbol, exception);
        }
    }

    private java.util.Optional<EastMoneyAnnualIndicator> readAnnualIndicator(JsonNode item) {
        String symbol = text(item, "SECURITY_CODE");
        if (symbol == null) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(new EastMoneyAnnualIndicator(
                symbol,
                text(item, "SECURITY_NAME_ABBR"),
                text(item, "REPORTDATE"),
                text(item, "DATATYPE"),
                percent(item, "WEIGHTAVG_ROE"),
                decimal(item, "MGJYXJJE"),
                percent(item, "XSMLL"),
                percent(item, "YSTZ"),
                percent(item, "SJLTZ"),
                decimal(item, "BASIC_EPS"),
                decimal(item, "BPS"),
                decimal(item, "TOTAL_OPERATE_INCOME"),
                decimal(item, "PARENT_NETPROFIT"),
                text(item, "ASSIGNDSCRPT"),
                percent(item, "ZXGXL")
        ));
    }

    java.util.Optional<EastMoneyQuote> readQuote(JsonNode item, Instant fetchedAt) {
        String symbol = text(item, "f12");
        String name = text(item, "f14");
        if (symbol == null || name == null) {
            return java.util.Optional.empty();
        }
        String market = marketName(item.path("f13").asInt(-1), symbol);
        Instant marketTimestamp = epochSecond(item, "f124");
        return java.util.Optional.of(new EastMoneyQuote(
                symbol,
                name,
                market,
                text(item, "f100"),
                positiveOrNull(scaled(item, "f2", 2)),
                scaled(item, "f3", 2),
                scaled(item, "f8", 2),
                decimal(item, "f5"),
                decimal(item, "f6"),
                scaled(item, "f9", 2),
                scaled(item, "f23", 2),
                scaled(item, "f115", 2),
                "东方财富行情",
                quoteUrl(symbol),
                fetchedAt,
                tradeDate(marketTimestamp),
                marketTimestamp,
                positiveOrNull(decimal(item, "f20")),
                positiveOrNull(scaled(item, "f17", 2)),
                positiveOrNull(scaled(item, "f15", 2)),
                positiveOrNull(scaled(item, "f16", 2)),
                positiveOrNull(scaled(item, "f10", 2)),
                positiveOrNull(decimal(item, "f21"))
        ));
    }

    java.util.Optional<EastMoneyQuote> readTencentQuote(String line, Instant fetchedAt) {
        int start = line.indexOf('"');
        int end = line.lastIndexOf('"');
        if (start < 0 || end <= start) {
            return java.util.Optional.empty();
        }
        String[] fields = line.substring(start + 1, end).split("~", -1);
        if (fields.length < 49) {
            return java.util.Optional.empty();
        }
        String symbol = normalize(fields[2]);
        String name = normalize(fields[1]);
        if (symbol == null || name == null) {
            return java.util.Optional.empty();
        }
        BigDecimal amount = decimal(fields[37]);
        if (amount != null) {
            amount = amount.multiply(BigDecimal.valueOf(10000));
        }
        BigDecimal totalMarketValue = positiveOrNull(decimal(fields[45]));
        BigDecimal circulatingMarketValue = positiveOrNull(decimal(fields[44]));
        if (totalMarketValue != null) {
            totalMarketValue = totalMarketValue.multiply(BigDecimal.valueOf(100000000));
        }
        if (circulatingMarketValue != null) {
            circulatingMarketValue = circulatingMarketValue.multiply(BigDecimal.valueOf(100000000));
        }
        Instant marketTimestamp = parseTencentQuoteTimestamp(fields[30]);
        return java.util.Optional.of(new EastMoneyQuote(
                symbol,
                name,
                marketName(symbol.startsWith("6") ? 1 : 0, symbol),
                null,
                decimal(fields[3]),
                decimal(fields[32]),
                decimal(fields[38]),
                tencentVolumeHands(symbol, decimal(fields[36])),
                amount,
                positiveOrNull(decimal(fields[39])),
                positiveOrNull(decimal(fields[46])),
                positiveOrNull(decimal(fields[39])),
                "腾讯行情",
                quoteUrl(symbol),
                fetchedAt,
                tradeDate(marketTimestamp),
                marketTimestamp,
                totalMarketValue,
                positiveOrNull(decimal(fields[5])),
                positiveOrNull(decimal(fields[33])),
                positiveOrNull(decimal(fields[34])),
                fields.length > 49 ? positiveOrNull(decimal(fields[49])) : null,
                circulatingMarketValue
        ));
    }

    private Instant epochSecond(JsonNode item, String field) {
        long value = item.path(field).asLong(0L);
        return value <= 0L ? null : Instant.ofEpochSecond(value);
    }

    private Instant parseTencentQuoteTimestamp(String value) {
        String normalized = normalize(value);
        if (normalized == null || normalized.length() != 14) {
            return null;
        }
        try {
            return LocalDateTime.parse(normalized, TENCENT_QUOTE_TIMESTAMP)
                    .atZone(CHINA_MARKET_ZONE)
                    .toInstant();
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private LocalDate tradeDate(Instant marketTimestamp) {
        return marketTimestamp == null ? null : marketTimestamp.atZone(CHINA_MARKET_ZONE).toLocalDate();
    }

    Optional<EastMoneyFundFlowSnapshot> readFundFlowSnapshot(JsonNode item, String requestedSymbol, Instant fetchedAt, String sourceUrl) {
        String symbol = firstText(text(item, "f12"), requestedSymbol);
        if (symbol == null) {
            return Optional.empty();
        }
        Instant marketTimestamp = epochSecond(item, "f124");
        return Optional.of(new EastMoneyFundFlowSnapshot(
                symbol,
                text(item, "f14"),
                decimal(item, "f62"),
                decimal(item, "f66"),
                decimal(item, "f72"),
                decimal(item, "f78"),
                decimal(item, "f84"),
                decimal(item, "f184"),
                decimal(item, "f69"),
                decimal(item, "f75"),
                decimal(item, "f81"),
                decimal(item, "f87"),
                "东方财富资金流",
                sourceUrl == null ? quoteUrl(symbol) : sourceUrl,
                fetchedAt,
                tradeDate(marketTimestamp),
                marketTimestamp
        ));
    }

    Optional<EastMoneyIndustryFundFlowSnapshot> readIndustryFundFlow(JsonNode item, Instant fetchedAt, String sourceUrl) {
        String code = text(item, "f12");
        String name = text(item, "f14");
        BigDecimal mainNetInflow = decimal(item, "f62");
        if (code == null || !BOARD_CODE_PATTERN.matcher(code).matches() || name == null) {
            return Optional.empty();
        }
        Instant marketTimestamp = epochSecond(item, "f124");
        int advancing = integer(item, "f104");
        int declining = integer(item, "f105");
        // This feed returns raw percentage integers; fltt=2 is not supported.
        int ratioScale = item.path("f152").asInt(2);
        return Optional.of(new EastMoneyIndustryFundFlowSnapshot(
                code,
                name,
                mainNetInflow,
                scaled(item, "f184", ratioScale),
                decimal(item, "f66"),
                scaled(item, "f69", ratioScale),
                decimal(item, "f72"),
                scaled(item, "f75", ratioScale),
                advancing,
                declining,
                Math.max(0, advancing + declining),
                "东方财富行业资金流",
                sourceUrl,
                fetchedAt,
                tradeDate(marketTimestamp),
                marketTimestamp
        ));
    }

    Optional<EastMoneyFundFlowPoint> readFundFlowPoint(String symbol, String rawLine) {
        if (rawLine == null || rawLine.isBlank()) {
            return Optional.empty();
        }
        String[] fields = rawLine.split(",", -1);
        if (fields.length < 6) {
            return Optional.empty();
        }
        return Optional.of(new EastMoneyFundFlowPoint(
                symbol,
                normalize(fields[0]),
                decimal(fields[1]),
                decimal(fields[2]),
                decimal(fields[3]),
                decimal(fields[4]),
                decimal(fields[5])
        ));
    }

    Optional<EastMoneyFundFlowSnapshot> readFundFlowDaySnapshot(String symbol, String rawLine, Instant fetchedAt, String sourceUrl) {
        if (rawLine == null || rawLine.isBlank()) {
            return Optional.empty();
        }
        String[] fields = rawLine.split(",", -1);
        if (fields.length < 11) {
            return Optional.empty();
        }
        String tradeDate = normalize(fields[0]);
        LocalDate parsedTradeDate = parseLocalDate(tradeDate);
        return Optional.of(new EastMoneyFundFlowSnapshot(
                symbol,
                null,
                decimal(fields[1]),
                decimal(fields[5]),
                decimal(fields[4]),
                decimal(fields[3]),
                decimal(fields[2]),
                decimal(fields[6]),
                decimal(fields[10]),
                decimal(fields[9]),
                decimal(fields[8]),
                decimal(fields[7]),
                tradeDate == null ? "东方财富资金流" : "东方财富资金流（日级最近交易日 " + tradeDate + "）",
                sourceUrl,
                fetchedAt,
                parsedTradeDate,
                null
        ));
    }

    private LocalDate parseLocalDate(String value) {
        try {
            return value == null ? null : LocalDate.parse(value);
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private java.util.Optional<EastMoneyKLine> readKLine(String symbol, String rawLine) {
        if (rawLine == null || rawLine.isBlank()) {
            return java.util.Optional.empty();
        }
        String[] fields = rawLine.split(",", -1);
        if (fields.length < 7) {
            return java.util.Optional.empty();
        }
        try {
            return java.util.Optional.of(new EastMoneyKLine(
                    symbol,
                    LocalDate.parse(fields[0]),
                    decimal(fields[1]),
                    decimal(fields[2]),
                    decimal(fields[3]),
                    decimal(fields[4]),
                    decimal(fields[5]),
                    decimal(fields[6]),
                    fields.length > 10 ? decimal(fields[10]) : null
            ));
        } catch (Exception exception) {
            return java.util.Optional.empty();
        }
    }

    java.util.Optional<EastMoneyIntradayPoint> readIntradayPoint(String symbol, String rawLine) {
        if (rawLine == null || rawLine.isBlank()) {
            return java.util.Optional.empty();
        }
        String[] fields = rawLine.split(",");
        if (fields.length < 8) {
            return java.util.Optional.empty();
        }
        try {
            return java.util.Optional.of(new EastMoneyIntradayPoint(
                    symbol,
                    LocalDateTime.parse(fields[0].replace(" ", "T")),
                    decimal(fields[1]),
                    decimal(fields[2]),
                    decimal(fields[3]),
                    decimal(fields[4]),
                    decimal(fields[5]),
                    decimal(fields[6]),
                    decimal(fields[7])
            ));
        } catch (Exception exception) {
            return java.util.Optional.empty();
        }
    }

    List<EastMoneyIntradayPoint> readTencentIntradayPoints(String symbol, String dateText, JsonNode rows) {
        if (rows == null || !rows.isArray() || rows.isEmpty()) {
            return List.of();
        }
        LocalDate tradeDate = parseTencentTradeDate(dateText);
        List<EastMoneyIntradayPoint> points = new ArrayList<>();
        BigDecimal previousVolume = BigDecimal.ZERO;
        BigDecimal previousAmount = BigDecimal.ZERO;
        for (JsonNode row : rows) {
            String[] fields = row.asText("").trim().split("\\s+");
            if (fields.length < 4) {
                continue;
            }
            try {
                LocalTime minute = LocalTime.of(
                        Integer.parseInt(fields[0].substring(0, 2)),
                        Integer.parseInt(fields[0].substring(2, 4))
                );
                BigDecimal price = decimal(fields[1]);
                BigDecimal cumulativeVolume = decimal(fields[2]);
                BigDecimal cumulativeAmount = decimal(fields[3]);
                if (price == null || cumulativeVolume == null || cumulativeAmount == null) {
                    continue;
                }
                BigDecimal minuteVolume = positiveDelta(cumulativeVolume, previousVolume);
                BigDecimal minuteAmount = positiveDelta(cumulativeAmount, previousAmount);
                BigDecimal averagePrice = tencentAveragePrice(price, cumulativeVolume, cumulativeAmount);
                points.add(new EastMoneyIntradayPoint(
                        symbol,
                        LocalDateTime.of(tradeDate, minute),
                        price,
                        price,
                        price,
                        price,
                        minuteVolume,
                        minuteAmount,
                        averagePrice
                ));
                previousVolume = cumulativeVolume;
                previousAmount = cumulativeAmount;
            } catch (Exception ignored) {
                // Ignore malformed minute rows from the remote feed.
            }
        }
        return points;
    }

    private BigDecimal tencentAveragePrice(BigDecimal price, BigDecimal cumulativeVolume, BigDecimal cumulativeAmount) {
        if (cumulativeVolume == null || cumulativeAmount == null || cumulativeVolume.compareTo(BigDecimal.ZERO) <= 0) {
            return price;
        }
        BigDecimal averageByLots = cumulativeAmount
                .divide(cumulativeVolume.multiply(new BigDecimal("100")), 4, RoundingMode.HALF_UP)
                .stripTrailingZeros();
        BigDecimal averageByShares = cumulativeAmount
                .divide(cumulativeVolume, 4, RoundingMode.HALF_UP)
                .stripTrailingZeros();
        if (price == null || price.compareTo(BigDecimal.ZERO) <= 0) {
            return averageByLots;
        }
        BigDecimal lotsDistance = averageByLots.subtract(price).abs();
        BigDecimal sharesDistance = averageByShares.subtract(price).abs();
        return sharesDistance.compareTo(lotsDistance) < 0 ? averageByShares : averageByLots;
    }

    private LocalDate parseTencentTradeDate(String dateText) {
        try {
            if (dateText != null && !dateText.isBlank()) {
                return LocalDate.parse(dateText, DateTimeFormatter.BASIC_ISO_DATE);
            }
        } catch (Exception ignored) {
            // Fall through to today when the feed omits or mangles the date.
        }
        return LocalDate.now();
    }

    private BigDecimal positiveDelta(BigDecimal current, BigDecimal previous) {
        if (current == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal delta = current.subtract(previous == null ? BigDecimal.ZERO : previous);
        return delta.compareTo(BigDecimal.ZERO) < 0 ? BigDecimal.ZERO : delta.stripTrailingZeros();
    }

    private java.util.Optional<EastMoneyKLine> readTencentKLine(String symbol, JsonNode row) {
        if (!row.isArray() || row.size() < 6) {
            return java.util.Optional.empty();
        }
        try {
            return java.util.Optional.of(new EastMoneyKLine(
                    symbol,
                    LocalDate.parse(row.get(0).asText()),
                    decimal(row.get(1).asText()),
                    decimal(row.get(2).asText()),
                    decimal(row.get(3).asText()),
                    decimal(row.get(4).asText()),
                    tencentVolumeHands(symbol, decimal(row.get(5).asText())),
                    null
            ));
        } catch (Exception exception) {
            return java.util.Optional.empty();
        }
    }

    private BigDecimal tencentVolumeHands(String symbol, BigDecimal volume) {
        // Tencent 688 quotes and daily bars report shares; the local quote/daily-bar unit is hands (100 shares).
        return volume != null && symbol != null && symbol.startsWith("688")
                ? volume.movePointLeft(2) : volume;
    }

    private String marketName(int marketCode, String symbol) {
        if (symbol.startsWith("8") || symbol.startsWith("4") || symbol.startsWith("92")) {
            return "北交所";
        }
        if (marketCode == 1 || symbol.startsWith("6")) {
            return "上交所";
        }
        return "深交所";
    }

    private String quoteUrl(String symbol) {
        if (symbol.startsWith("6")) {
            return "https://quote.eastmoney.com/sh" + symbol + ".html";
        }
        if (symbol.startsWith("8") || symbol.startsWith("4") || symbol.startsWith("92")) {
            return "https://quote.eastmoney.com/bj" + symbol + ".html";
        }
        return "https://quote.eastmoney.com/sz" + symbol + ".html";
    }

    private String encodeFilter(String filter) {
        return URLEncoder.encode(filter, StandardCharsets.UTF_8);
    }

    private String encodeQueryValue(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull() || "-".equals(value.asText())) {
            return null;
        }
        return value.asText();
    }

    private BigDecimal decimal(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull() || "-".equals(value.asText())) {
            return null;
        }
        return BigDecimal.valueOf(value.asDouble()).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros();
    }

    private int integer(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull() || "-".equals(value.asText())) {
            return 0;
        }
        return value.asInt(0);
    }

    private BigDecimal percent(JsonNode node, String field) {
        BigDecimal value = decimal(node, field);
        if (value == null) {
            return null;
        }
        return value.divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP).stripTrailingZeros();
    }

    private BigDecimal decimal(String rawValue) {
        String value = normalize(rawValue);
        if (value == null || "-".equals(value)) {
            return null;
        }
        try {
            return new BigDecimal(value).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros();
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private BigDecimal positiveOrNull(BigDecimal value) {
        if (value == null || value.compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }
        return value;
    }

    private BigDecimal firstPresent(BigDecimal primary, BigDecimal fallback) {
        if (primary != null && primary.compareTo(BigDecimal.ZERO) > 0) {
            return primary;
        }
        return fallback;
    }

    private String firstText(String primary, String fallback) {
        return primary == null ? fallback : primary;
    }

    private BigDecimal scaled(JsonNode node, String field, int scale) {
        BigDecimal value = decimal(node, field);
        if (value == null) {
            return null;
        }
        return value.movePointLeft(scale).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros();
    }

    private String tencentCode(String symbol) {
        if (symbol == null || symbol.isBlank()) {
            return null;
        }
        if (symbol.startsWith("6")) {
            return "sh" + symbol;
        }
        if (symbol.startsWith("0") || symbol.startsWith("3")) {
            return "sz" + symbol;
        }
        if (symbol.startsWith("8") || symbol.startsWith("4") || symbol.startsWith("92")) {
            return "bj" + symbol;
        }
        return null;
    }

    private String secId(String symbol) {
        if (symbol == null || symbol.isBlank()) {
            return null;
        }
        if (symbol.startsWith("6")) {
            return "1." + symbol;
        }
        if (symbol.startsWith("0") || symbol.startsWith("3")) {
            return "0." + symbol;
        }
        if (symbol.startsWith("8") || symbol.startsWith("4") || symbol.startsWith("92")) {
            return "0." + symbol;
        }
        return null;
    }

    private String f10Code(String symbol) {
        if (symbol == null || symbol.isBlank()) {
            return null;
        }
        if (symbol.startsWith("6")) {
            return "SH" + symbol;
        }
        if (symbol.startsWith("0") || symbol.startsWith("3")) {
            return "SZ" + symbol;
        }
        if (symbol.startsWith("8") || symbol.startsWith("4") || symbol.startsWith("92")) {
            return "BJ" + symbol;
        }
        return null;
    }

    private String dateParam(LocalDate date) {
        return date.toString().replace("-", "");
    }

    private boolean isYearEndReportDate(String reportDate) {
        return reportDate != null && reportDate.contains("-12-31");
    }

    private String normalize(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim();
        return normalized.isEmpty() ? null : normalized;
    }

    private String normalizeIndustry(String value) {
        String normalized = normalize(value);
        return normalized == null ? null : normalized.toUpperCase();
    }

    private String configured(String value, String fallback) {
        String normalized = normalize(value);
        return normalized == null ? fallback : normalized;
    }

    private boolean hasFundFlowValues(EastMoneyFundFlowSnapshot snapshot) {
        return snapshot.mainNetInflow() != null
                || snapshot.superLargeNetInflow() != null
                || snapshot.largeNetInflow() != null
                || snapshot.mediumNetInflow() != null
                || snapshot.smallNetInflow() != null;
    }

    private List<JsonNode> diffItems(JsonNode diff) {
        List<JsonNode> items = new ArrayList<>();
        if (diff.isObject()) {
            Iterator<JsonNode> elements = diff.elements();
            while (elements.hasNext()) {
                items.add(elements.next());
            }
        } else if (diff.isArray()) {
            for (JsonNode item : diff) {
                items.add(item);
            }
        }
        return items;
    }

    private String sampleBody(String body) {
        if (body == null || body.isBlank()) {
            return "空响应";
        }
        String compactBody = body.replaceAll("\\s+", " ");
        if (compactBody.length() <= 160) {
            return compactBody;
        }
        return compactBody.substring(0, 160);
    }

    private record IndustryMatch(EastMoneyIndustryBoard board, int score) {
    }

    private record CachedIndustryBoards(List<EastMoneyIndustryBoard> boards, Instant expiresAt) {
    }

    private record CachedQuotes(List<EastMoneyQuote> quotes, Instant expiresAt) {
    }

    private record CachedBoardStockFundFlows(List<EastMoneyStockFundFlowRank> ranks, Instant expiresAt) {
    }

}
