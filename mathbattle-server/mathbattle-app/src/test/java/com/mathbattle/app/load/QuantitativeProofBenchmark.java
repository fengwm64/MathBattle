package com.mathbattle.app.load;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathbattle.domain.battle.BattleRoomFsm;
import com.mathbattle.domain.battle.BattleType;
import com.mathbattle.domain.battle.RoomPhase;
import com.mathbattle.domain.battle.RoomPlayerState;
import com.mathbattle.domain.battle.RoomSnapshot;
import com.mathbattle.domain.battle.TimerType;
import com.mathbattle.domain.question.AnswerFormat;
import com.mathbattle.domain.question.AnswerJudge;
import com.mathbattle.domain.question.AnswerSpec;
import com.mathbattle.domain.question.GeneratedQuestion;
import com.mathbattle.domain.question.HandwritingCapabilityValidator;
import com.mathbattle.domain.question.ModeSpec;
import com.mathbattle.domain.question.QuestionRecipeRegistry;
import com.mathbattle.domain.question.QuestionSetAssembler;
import com.mathbattle.domain.rating.Glicko2Calculator;
import com.mathbattle.domain.user.ClientCapability;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;

import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

/**
 * Comprehensive quantitative benchmark suite covering:
 * - CPU-1: 33-mode Question Engine (330,000 questions) + HandwritingCapabilityValidator + Answer-Length Non-Disclosure
 * - CPU-2: AnswerJudge (500,000 judgments across all 5 AnswerFormats)
 * - CPU-3: BattleRoomFsm (10,000 full 10-question PvP lifecycles)
 * - CPU-4: Glicko2Calculator (100,000 match updates + Glickman p.4 exact deviation)
 * - REST-1..5 & SEC-1: 32 virtual threads x 500 live HTTP requests per endpoint (16,000 reqs each) + 0-leak audit
 */
public final class QuantitativeProofBenchmark {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .proxy(ProxySelector.of(null))
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private QuantitativeProofBenchmark() {
    }

    public static void main(String[] args) throws Exception {
        String httpBase = System.getenv().getOrDefault("BENCH_HTTP_BASE", "http://127.0.0.1:8080");
        System.out.println("=== MATHBATTLE QUANTITATIVE PROOF BENCHMARK ===");

        runCpu1QuestionEngine();
        runCpu2AnswerJudge();
        runCpu3BattleRoomFsm();
        runCpu4Glicko2();
        runRestBenchmarks(httpBase);

        System.out.println("=== ALL QUANTITATIVE BENCHMARKS COMPLETED SUCCESSFULLY ===");
    }

    private static List<ModeSpec> buildAll33Modes() {
        Set<ClientCapability> hw = Set.of(ClientCapability.HANDWRITING_17);
        Set<AnswerFormat> rel = Set.of(AnswerFormat.RELATION);
        Set<AnswerFormat> num = Set.of(AnswerFormat.INTEGER);
        Set<AnswerFormat> fracOrInt = Set.of(AnswerFormat.FRACTION, AnswerFormat.INTEGER);
        Set<AnswerFormat> fracOnly = Set.of(AnswerFormat.FRACTION);
        Set<AnswerFormat> decCapable = EnumSet.of(AnswerFormat.INTEGER, AnswerFormat.FIXED_DIGIT_BLANK, AnswerFormat.DECIMAL);

        return List.of(
                new ModeSpec(1, "10以内比大小", "", 1, rel, hw, "COMPARISON", Map.of("variant", "INT", "maxVal", 10), 250, 5, true),
                new ModeSpec(2, "整数比大小", "", 1, rel, hw, "COMPARISON", Map.of("variant", "INT", "maxVal", 1000, "largeMix", true), 280, 5, true),
                new ModeSpec(3, "五以内加减法", "", 1, num, hw, "ADD_SUB", Map.of("variant", "BOUNDED", "maxSum", 5), 250, 5, true),
                new ModeSpec(4, "十以内加减法", "", 1, num, hw, "ADD_SUB", Map.of("variant", "BOUNDED", "maxSum", 10), 280, 5, true),
                new ModeSpec(5, "五以内比大小", "", 1, rel, hw, "COMPARISON", Map.of("variant", "INT", "maxVal", 5), 250, 5, true),
                new ModeSpec(6, "20以内比大小", "", 1, rel, hw, "COMPARISON", Map.of("variant", "INT", "maxVal", 20), 260, 5, true),
                new ModeSpec(7, "20以内加减法", "", 1, num, hw, "ADD_SUB", Map.of("variant", "BOUNDED", "maxSum", 20), 300, 5, true),
                new ModeSpec(8, "100以内比大小", "", 2, rel, hw, "COMPARISON", Map.of("variant", "INT", "maxVal", 100), 280, 5, true),
                new ModeSpec(9, "100以内加减法", "", 2, num, hw, "ADD_SUB", Map.of("variant", "BOUNDED", "maxSum", 100), 350, 5, true),
                new ModeSpec(10, "100以内复杂加减法", "", 3, num, hw, "ADD_SUB", Map.of("variant", "CARRY_BORROW_100"), 400, 5, true),
                new ModeSpec(11, "表内乘法", "", 2, num, hw, "MUL_DIV", Map.of("variant", "TABLE_MUL"), 300, 5, true),
                new ModeSpec(12, "表内除法", "", 2, num, hw, "MUL_DIV", Map.of("variant", "TABLE_DIV"), 320, 5, true),
                new ModeSpec(13, "万内数比大小", "", 2, rel, hw, "COMPARISON", Map.of("variant", "INT", "maxVal", 10000), 300, 5, true),
                new ModeSpec(14, "整千整百加减法", "", 3, num, hw, "ADD_SUB", Map.of("variant", "ROUND_HUNDREDS_THOUSANDS"), 450, 5, true),
                new ModeSpec(15, "有余数除法", "", 3, num, hw, "MUL_DIV", Map.of("variant", "DIV_REMAINDER"), 450, 5, true),
                new ModeSpec(16, "两三位数加减法", "", 3, num, hw, "ADD_SUB", Map.of("variant", "MULTI_DIGIT_2_3"), 500, 5, true),
                new ModeSpec(17, "多位数乘一位数口算", "", 3, num, hw, "MUL_DIV", Map.of("variant", "MULTI_BY_ONE_MUL"), 500, 5, true),
                new ModeSpec(18, "混合运算", "", 4, num, hw, "MIXED_AST", Map.of(), 550, 5, true),
                new ModeSpec(19, "多位数除一位数口算", "", 3, num, hw, "MUL_DIV", Map.of("variant", "MULTI_BY_ONE_DIV"), 500, 5, true),
                new ModeSpec(20, "分数比大小", "", 4, rel, hw, "COMPARISON", Map.of("variant", "FRACTION"), 400, 5, true),
                new ModeSpec(21, "小数比大小", "", 4, rel, hw, "COMPARISON", Map.of("variant", "DECIMAL"), 350, 5, true),
                new ModeSpec(22, "大数的比较与改写", "", 4, EnumSet.of(AnswerFormat.INTEGER, AnswerFormat.RELATION), hw, "LARGE_NUMBER", Map.of(), 450, 5, true),
                new ModeSpec(23, "多位数乘法口算", "", 4, num, hw, "MUL_DIV", Map.of("variant", "MULTI_DIGIT_MUL"), 600, 5, true),
                new ModeSpec(24, "多位数除法口算", "", 4, num, hw, "MUL_DIV", Map.of("variant", "MULTI_DIGIT_DIV"), 600, 5, true),
                new ModeSpec(25, "分数的简单加减法", "", 4, fracOrInt, hw, "FRACTION", Map.of("variant", "SAME_DENOM"), 450, 5, true),
                new ModeSpec(26, "小数的简单加减法", "", 4, decCapable, hw, "DECIMAL_PI", Map.of("variant", "DEC_ADD_SUB"), 450, 5, true),
                new ModeSpec(27, "整数乘除法口算", "", 5, num, hw, "MUL_DIV", Map.of("variant", "INT_MUL_DIV"), 550, 5, true),
                new ModeSpec(28, "小数乘法口算", "", 5, decCapable, hw, "DECIMAL_PI", Map.of("variant", "DEC_MUL"), 550, 5, true),
                new ModeSpec(29, "小数除法口算", "", 5, decCapable, hw, "DECIMAL_PI", Map.of("variant", "DEC_DIV"), 550, 5, true),
                new ModeSpec(30, "约分分数与除法", "", 5, fracOnly, hw, "FRACTION", Map.of("variant", "SIMPLIFY_DIV"), 500, 5, true),
                new ModeSpec(31, "分数的加减法", "", 5, fracOrInt, hw, "FRACTION", Map.of("variant", "UNLIKE_DENOM"), 600, 5, true),
                new ModeSpec(32, "百分数的简单计算", "", 5, num, hw, "PERCENTAGE", Map.of(), 550, 5, true),
                new ModeSpec(33, "3.14平方数有关口算", "", 5, decCapable, hw, "DECIMAL_PI", Map.of("variant", "PI_SQUARES"), 550, 5, true)
        );
    }

    private static void runCpu1QuestionEngine() {
        List<ModeSpec> modes = buildAll33Modes();
        QuestionSetAssembler assembler = new QuestionSetAssembler(new QuestionRecipeRegistry());
        Set<ClientCapability> caps = Set.of(ClientCapability.HANDWRITING_17);
        int perModeCount = 10_000;
        int batchesPerMode = perModeCount / 5;

        // Warmup
        for (ModeSpec m : modes) {
            assembler.assemble(m, 5, 77L + m.modeId(), caps);
        }

        long totalQuestions = 0;
        long decimalLeaks = 0;
        long validatorPasses = 0;
        Set<Integer> oracleCheckModes = Set.of(26, 28, 29, 32, 33);
        int oracleCleanModes = 0;

        long t0 = System.nanoTime();
        for (ModeSpec mode : modes) {
            Set<Integer> integerMaxLengths = new HashSet<>();
            Set<Integer> actualAnswerLengths = new HashSet<>();
            for (int b = 0; b < batchesPerMode; b++) {
                List<GeneratedQuestion> qs = assembler.assemble(mode, 5, 100_000L * mode.modeId() + b, caps);
                for (GeneratedQuestion q : qs) {
                    HandwritingCapabilityValidator.validate(mode, q, caps);
                    validatorPasses++;
                    totalQuestions++;
                    if (q.correctAnswer().contains(".")) {
                        decimalLeaks++;
                    }
                    if (oracleCheckModes.contains(mode.modeId()) && q.answerSpec().format() == AnswerFormat.INTEGER) {
                        if (q.answerSpec().maxLength() < 3) {
                            throw new AssertionError("Narrow INTEGER maxLength oracle in mode " + mode.modeId()
                                    + ": ans=" + q.correctAnswer() + " maxLength=" + q.answerSpec().maxLength());
                        }
                        integerMaxLengths.add(q.answerSpec().maxLength());
                        actualAnswerLengths.add(q.correctAnswer().length());
                    }
                }
            }
            if (oracleCheckModes.contains(mode.modeId())) {
                boolean okBounds = !integerMaxLengths.isEmpty() && integerMaxLengths.stream().allMatch(l -> l >= 3);
                boolean okLen = (mode.modeId() == 33)
                        ? integerMaxLengths.equals(Set.of(4))
                        : actualAnswerLengths.size() >= 2;
                if (okBounds && okLen) {
                    oracleCleanModes++;
                } else {
                    throw new AssertionError("Answer length oracle check failed in mode " + mode.modeId()
                            + ": maxLengths=" + integerMaxLengths + " actualLens=" + actualAnswerLengths);
                }
            }
        }
        double elapsedMs = (System.nanoTime() - t0) / 1_000_000.0;
        double qps = totalQuestions / (elapsedMs / 1000.0);
        double usPerQ = (elapsedMs * 1000.0) / totalQuestions;

        if (decimalLeaks != 0 || oracleCleanModes != oracleCheckModes.size()) {
            throw new AssertionError("CPU-1 invariant failed: decimalLeaks=" + decimalLeaks);
        }
        System.out.printf(Locale.ROOT,
                "CPU-1 QuestionEngine+Validator: modes=33 totalQuestions=%d validatorPasses=%d decimalLeaks=%d oracleCleanModes=%d/%d elapsedMs=%.2f throughput=%.0f q/s usPerQ=%.2f%n",
                totalQuestions, validatorPasses, decimalLeaks, oracleCleanModes, oracleCheckModes.size(), elapsedMs, qps, usPerQ);
    }

    private static void runCpu2AnswerJudge() {
        record JudgeCase(AnswerSpec spec, String expected, String submitted, boolean expectCorrect) {
        }
        List<JudgeCase> cases = List.of(
                new JudgeCase(AnswerSpec.relation(), ">", ">", true),
                new JudgeCase(AnswerSpec.relation(), "<", ">", false),
                new JudgeCase(AnswerSpec.relation(), "=", " =", true),
                new JudgeCase(AnswerSpec.integer(4), "42", "0042", true),
                new JudgeCase(AnswerSpec.integer(3), "999", "1000", false),
                new JudgeCase(AnswerSpec.fraction(true), "3/4", "6/8", false),
                new JudgeCase(AnswerSpec.fraction(true), "3/4", "3/4", true),
                new JudgeCase(AnswerSpec.fraction(false), "3/4", "6/8", true),
                new JudgeCase(AnswerSpec.fixedDigitBlank(2), "05", "05", true),
                new JudgeCase(AnswerSpec.fixedDigitBlank(2), "05", "5", false),
                new JudgeCase(AnswerSpec.decimal(6), "3.14", "03.140", true),
                new JudgeCase(AnswerSpec.decimal(6), "3.14", "3.15", false)
        );

        // Warmup
        for (int i = 0; i < 10_000; i++) {
            var c = cases.get(i % cases.size());
            AnswerJudge.judge(c.spec(), c.expected(), c.submitted());
        }

        int iterations = 500_000;
        long correctMatches = 0;
        long t0 = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            var c = cases.get(i % cases.size());
            var res = AnswerJudge.judge(c.spec(), c.expected(), c.submitted());
            if (res.correct() != c.expectCorrect()) {
                throw new AssertionError("Judge mismatch for case " + c);
            }
            if (res.correct()) {
                correctMatches++;
            }
        }
        long elapsedNanos = System.nanoTime() - t0;
        double elapsedMs = elapsedNanos / 1_000_000.0;
        double opsPerSec = iterations / (elapsedNanos / 1_000_000_000.0);
        double nsPerOp = (double) elapsedNanos / iterations;

        System.out.printf(Locale.ROOT,
                "CPU-2 AnswerJudge: evals=%d correct=%d formats=5 elapsedMs=%.2f throughput=%.0f ops/s nsPerOp=%.1f%n",
                iterations, correctMatches, elapsedMs, opsPerSec, nsPerOp);
    }

    private static void runCpu3BattleRoomFsm() {
        List<GeneratedQuestion> q10 = IntStream.rangeClosed(1, 10)
                .mapToObj(i -> new GeneratedQuestion(
                        i, 11, i + " * 2 =", String.valueOf(i * 2),
                        AnswerSpec.integer(3), "fp-" + i, 1.0, "MUL"))
                .toList();
        RoomPlayerState p1Base = new RoomPlayerState(
                10001L, "P1", "", 1500.0, "t1", "s1",
                false, 1, 0, 0, 0L, 0L, true, 0L, 0L, 0L, 0, 0L, List.of());
        RoomPlayerState p2Base = new RoomPlayerState(
                10002L, "P2", "", 1500.0, "t2", "s2",
                false, 1, 0, 0, 0L, 0L, true, 0L, 0L, 0L, 0, 0L, List.of());

        // Warmup
        for (int i = 0; i < 200; i++) {
            simulateOne10QMatch(i + 1L, p1Base, p2Base, q10);
        }

        int matches = 10_000;
        int transitionsPerMatch = 13; // 2 MarkReady + COUNTDOWN_END + 10 SubmitAnswer -> SETTLING
        long totalTransitions = (long) matches * transitionsPerMatch;
        long settledCount = 0;

        long t0 = System.nanoTime();
        for (int i = 1; i <= matches; i++) {
            RoomSnapshot end = simulateOne10QMatch(i, p1Base, p2Base, q10);
            if (end.phase() != RoomPhase.SETTLING || !Long.valueOf(10001L).equals(end.winnerId())) {
                throw new AssertionError("FSM final state mismatch at match " + i + ": " + end.phase());
            }
            settledCount++;
        }
        double elapsedMs = (System.nanoTime() - t0) / 1_000_000.0;
        double matchesPerSec = matches / (elapsedMs / 1000.0);
        double transitionsPerSec = totalTransitions / (elapsedMs / 1000.0);

        System.out.printf(Locale.ROOT,
                "CPU-3 BattleRoomFsm: matches=%d transitions=%d settled=%d elapsedMs=%.2f matchesPerSec=%.0f transitionsPerSec=%.0f%n",
                matches, totalTransitions, settledCount, elapsedMs, matchesPerSec, transitionsPerSec);
    }

    private static RoomSnapshot simulateOne10QMatch(long id, RoomPlayerState p1, RoomPlayerState p2, List<GeneratedQuestion> q10) {
        long now = 1_700_000_000_000L + id * 1000L;
        RoomSnapshot s = BattleRoomFsm.createInitial(
                id, "att-" + id, 1L, true, BattleType.RANKED_PVP, 1, 11, p1, p2, q10, now, 42L);
        s = BattleRoomFsm.apply(s, new BattleRoomFsm.RoomCommand.MarkReady(10001L, "s1"), now + 50).nextState();
        s = BattleRoomFsm.apply(s, new BattleRoomFsm.RoomCommand.MarkReady(10002L, "s2"), now + 100).nextState();
        s = BattleRoomFsm.apply(s,
                new BattleRoomFsm.RoomCommand.TimerTick(TimerType.COUNTDOWN_END, id + ":COUNTDOWN_END:1"),
                s.countdownEndMs()).nextState();
        long t = s.matchStartMs();
        for (int q = 1; q <= 10; q++) {
            t += 260L;
            var out = BattleRoomFsm.apply(s,
                    new BattleRoomFsm.RoomCommand.SubmitAnswer(10001L, "s1", "a-" + id + "-" + q, q, String.valueOf(q * 2)),
                    t);
            s = out.nextState();
        }
        return s;
    }

    private static void runCpu4Glicko2() {
        var gmPlayer = new Glicko2Calculator.PlayerState(1500.0, 200.0, 0.06);
        var gmOutcomes = List.of(
                new Glicko2Calculator.OpponentOutcome(1400.0, 30.0, 1.0),
                new Glicko2Calculator.OpponentOutcome(1550.0, 100.0, 0.0),
                new Glicko2Calculator.OpponentOutcome(1700.0, 300.0, 0.0)
        );
        var gmUpdated = Glicko2Calculator.updateForPeriod(gmPlayer, gmOutcomes, 1.0, 0.5);
        double errRating = Math.abs(gmUpdated.newRating() - 1464.06);
        double errRd = Math.abs(gmUpdated.newRd() - 151.52);
        double errVol = Math.abs(gmUpdated.newVol() - 0.05999);
        if (errRating > 0.05 || errRd > 0.05 || errVol > 0.0001) {
            throw new AssertionError("Glickman p.4 verification failed");
        }

        var p1 = new Glicko2Calculator.PlayerState(1520.0, 140.0, 0.06);
        var p2 = new Glicko2Calculator.PlayerState(1490.0, 120.0, 0.06);
        long now = 1_750_000_000_000L;

        // Warmup
        for (int i = 0; i < 5_000; i++) {
            Glicko2Calculator.updateSingleMatch(p1, p2, (i % 3) * 0.5, now, now - 60_000L);
        }

        int updates = 100_000;
        double deltaSink = 0;
        long t0 = System.nanoTime();
        for (int i = 0; i < updates; i++) {
            var u = Glicko2Calculator.updateSingleMatch(p1, p2, (i % 3) * 0.5, now, now - 60_000L);
            deltaSink += u.ratingDelta();
        }
        double elapsedMs = (System.nanoTime() - t0) / 1_000_000.0;
        double opsPerSec = updates / (elapsedMs / 1000.0);

        System.out.printf(Locale.ROOT,
                "CPU-4 Glicko2Calculator: updates=%d elapsedMs=%.2f throughput=%.0f updates/s glickmanErrRating=%.4f glickmanErrRd=%.4f glickmanErrVol=%.6f sink=%.1f%n",
                updates, elapsedMs, opsPerSec, errRating, errRd, errVol, deltaSink);
    }

    private static void runRestBenchmarks(String httpBase) throws Exception {
        String key = "quant_" + System.currentTimeMillis();
        HttpRequest loginReq = HttpRequest.newBuilder(URI.create(httpBase + "/api/v1/auth/mock-login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"mockUserKey\":\"" + key + "\",\"username\":\"QuantBench\"}"))
                .build();
        HttpResponse<String> loginRes = HTTP.send(loginReq, HttpResponse.BodyHandlers.ofString());
        if (loginRes.statusCode() != 200) {
            throw new IllegalStateException("mock-login failed HTTP " + loginRes.statusCode() + ": " + loginRes.body());
        }
        JsonNode loginJson = MAPPER.readTree(loginRes.body());
        String accessToken = loginJson.path("data").path("accessToken").asText();
        if (accessToken == null || accessToken.isBlank()) {
            throw new IllegalStateException("Missing accessToken from mock-login");
        }

        ConcurrentLinkedQueue<String> createdPracticeSessions = new ConcurrentLinkedQueue<>();
        int threads = 32;
        int requestsPerThread = 500; // 16,000 live HTTP requests per endpoint

        benchmarkRestEndpoint(httpBase, "/api/v1/game/categories", null, threads, requestsPerThread, false, createdPracticeSessions, "REST-1 categories");
        benchmarkRestEndpoint(httpBase, "/api/v1/game/leaderboard?limit=20", accessToken, threads, requestsPerThread, false, createdPracticeSessions, "REST-2 leaderboard");
        benchmarkRestEndpoint(httpBase, "/api/v1/user/profile", accessToken, threads, requestsPerThread, false, createdPracticeSessions, "REST-3 user_profile");
        benchmarkRestEndpoint(httpBase, "/api/v1/game/practice/start?modeId=1&count=10", accessToken, threads, requestsPerThread, true, createdPracticeSessions, "REST-4 practice_start");
        benchmarkRestEndpoint(httpBase, "/api/v1/battle/active", accessToken, threads, requestsPerThread, false, createdPracticeSessions, "REST-5 battle_active");

        cleanupPracticeSessions(createdPracticeSessions);
    }

    private static void benchmarkRestEndpoint(
            String httpBase,
            String path,
            String bearerToken,
            int threads,
            int requestsPerThread,
            boolean auditPracticeLeaks,
            ConcurrentLinkedQueue<String> sessionIdsOut,
            String label
    ) throws Exception {
        URI uri = URI.create(httpBase + path);
        // Warmup
        for (int i = 0; i < 40; i++) {
            HttpRequest.Builder b = HttpRequest.newBuilder(uri).GET();
            if (bearerToken != null) b.header("Authorization", "Bearer " + bearerToken);
            HttpResponse<String> w = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
            if (w.statusCode() != 200) {
                throw new IllegalStateException(label + " warmup HTTP " + w.statusCode());
            }
            if (auditPracticeLeaks) {
                collectPracticeSessionId(w.body(), sessionIdsOut);
            }
        }

        int total = threads * requestsPerThread;
        long[] latenciesNs = new long[total];
        AtomicInteger okCount = new AtomicInteger();
        AtomicInteger failCount = new AtomicInteger();
        AtomicInteger leakCount = new AtomicInteger();
        AtomicLong totalBytes = new AtomicLong();
        CountDownLatch latch = new CountDownLatch(threads);

        long wallStart = System.nanoTime();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int t = 0; t < threads; t++) {
                final int threadIdx = t;
                pool.submit(() -> {
                    try {
                        for (int r = 0; r < requestsPerThread; r++) {
                            int slot = threadIdx * requestsPerThread + r;
                            HttpRequest.Builder reqB = HttpRequest.newBuilder(uri).GET().timeout(Duration.ofSeconds(10));
                            if (bearerToken != null) {
                                reqB.header("Authorization", "Bearer " + bearerToken);
                            }
                            long s0 = System.nanoTime();
                            try {
                                HttpResponse<String> resp = HTTP.send(reqB.build(), HttpResponse.BodyHandlers.ofString());
                                latenciesNs[slot] = System.nanoTime() - s0;
                                String body = resp.body() != null ? resp.body() : "";
                                totalBytes.addAndGet(body.length());
                                if (resp.statusCode() == 200) {
                                    okCount.incrementAndGet();
                                    if (auditPracticeLeaks) {
                                        if (body.contains("correctAnswer")
                                                || body.contains("correct_answer")
                                                || body.contains("opponentAnswers")) {
                                            leakCount.incrementAndGet();
                                        }
                                        collectPracticeSessionId(body, sessionIdsOut);
                                    }
                                } else {
                                    failCount.incrementAndGet();
                                }
                            } catch (Exception e) {
                                latenciesNs[slot] = System.nanoTime() - s0;
                                failCount.incrementAndGet();
                            }
                        }
                    } finally {
                        latch.countDown();
                    }
                });
            }
            latch.await();
        }
        double wallSec = (System.nanoTime() - wallStart) / 1_000_000_000.0;
        Arrays.sort(latenciesNs);
        double p50 = latenciesNs[(int) (total * 0.50)] / 1_000_000.0;
        double p95 = latenciesNs[(int) (total * 0.95)] / 1_000_000.0;
        double p99 = latenciesNs[Math.min(total - 1, (int) (total * 0.99))] / 1_000_000.0;
        double qps = total / wallSec;
        double avgBytes = (double) totalBytes.get() / total;

        System.out.printf(Locale.ROOT,
                "%s: total=%d ok=%d fail=%d qps=%.1f wallSec=%.2f p50Ms=%.2f p95Ms=%.2f p99Ms=%.2f avgBytes=%.1f%n",
                label, total, okCount.get(), failCount.get(), qps, wallSec, p50, p95, p99, avgBytes);
        if (auditPracticeLeaks) {
            System.out.printf(Locale.ROOT,
                    "SEC-1 practice_zero_leakage: responses=%d avgBytes=%.1f leakedAnswers=%d%n",
                    total, avgBytes, leakCount.get());
        }
        if (failCount.get() > 0 || leakCount.get() > 0) {
            throw new AssertionError(label + " failed=" + failCount.get() + " leaks=" + leakCount.get());
        }
    }

    private static void collectPracticeSessionId(String body, ConcurrentLinkedQueue<String> out) {
        int idx = body.indexOf("\"sessionId\":\"");
        if (idx >= 0) {
            int start = idx + "\"sessionId\":\"".length();
            int end = body.indexOf('"', start);
            if (end > start) {
                out.add("mb:practice:" + body.substring(start, end));
            }
        }
    }

    private static void cleanupPracticeSessions(ConcurrentLinkedQueue<String> keys) {
        String host = System.getenv("REDIS_HOST");
        if (host == null || host.isBlank() || keys.isEmpty()) {
            return;
        }
        int port = Integer.parseInt(System.getenv().getOrDefault("REDIS_PORT", "6379"));
        int db = Integer.parseInt(System.getenv().getOrDefault("REDIS_DB", "0"));
        String user = System.getenv("REDIS_USER");
        String pass = System.getenv("REDIS_PASSWORD");
        RedisURI.Builder uriB = RedisURI.builder().withHost(host).withPort(port).withDatabase(db);
        if (user != null && !user.isBlank() && pass != null && !pass.isBlank()) {
            uriB.withAuthentication(user, pass.toCharArray());
        } else if (pass != null && !pass.isBlank()) {
            uriB.withPassword(pass.toCharArray());
        }
        try (RedisClient client = RedisClient.create(uriB.build());
             StatefulRedisConnection<String, String> conn = client.connect()) {
            var sync = conn.sync();
            List<String> batch = new ArrayList<>(500);
            long deleted = 0;
            String k;
            while ((k = keys.poll()) != null) {
                batch.add(k);
                if (batch.size() >= 500) {
                    deleted += sync.unlink(batch.toArray(String[]::new));
                    batch.clear();
                }
            }
            if (!batch.isEmpty()) {
                deleted += sync.unlink(batch.toArray(String[]::new));
            }
            System.out.println("Cleaned practice session keys from Redis: " + deleted);
        } catch (Exception e) {
            System.err.println("Warning: practice key cleanup failed: " + e.getMessage());
        }
    }
}
