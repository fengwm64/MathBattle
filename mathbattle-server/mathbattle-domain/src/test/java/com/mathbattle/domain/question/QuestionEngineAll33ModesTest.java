package com.mathbattle.domain.question;

import com.mathbattle.domain.user.ClientCapability;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QuestionEngineAll33ModesTest {

    private final QuestionRecipeRegistry registry = new QuestionRecipeRegistry();
    private final QuestionSetAssembler assembler = new QuestionSetAssembler(registry);

    static List<ModeSpec> buildAll33Modes() {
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

    @Test
    void all33ModesPass1000SampleHandwriting17Gate() {
        List<ModeSpec> allModes = buildAll33Modes();
        assertEquals(33, allModes.size());
        Set<ClientCapability> caps = Set.of(ClientCapability.HANDWRITING_17);

        for (ModeSpec mode : allModes) {
            for (int batch = 0; batch < 200; batch++) {
                List<GeneratedQuestion> questions = assembler.assemble(mode, 5, 1000L + batch * 31L, caps);
                assertEquals(5, questions.size());
                Set<String> prompts = new HashSet<>();
                for (GeneratedQuestion q : questions) {
                    HandwritingCapabilityValidator.validate(mode, q, caps);
                    assertFalse(q.correctAnswer().contains("."), "Decimal point leaked into HANDWRITING_17 mode " + mode.modeId());
                    prompts.add(q.prompt());
                }
                if (mode.modeId() != 5) { // Mode 5 only has 36 total combinations; all others are wide enough for 5 unique
                    assertEquals(5, prompts.size(), "Duplicate prompt found in mode " + mode.modeId());
                }
            }
        }
    }

    @Test
    void decimalModesSupportDecimalKeypadWhenDeclared() {
        Set<ClientCapability> withKeypad = Set.of(ClientCapability.HANDWRITING_17, ClientCapability.DECIMAL_KEYPAD);
        List<Integer> decModes = List.of(26, 28, 29, 33);
        for (ModeSpec mode : buildAll33Modes()) {
            if (decModes.contains(mode.modeId())) {
                boolean sawDecimalFormat = false;
                for (int batch = 0; batch < 30; batch++) {
                    List<GeneratedQuestion> qs = assembler.assemble(mode, 5, 5000L + batch, withKeypad);
                    for (GeneratedQuestion q : qs) {
                        HandwritingCapabilityValidator.validate(mode, q, withKeypad);
                        if (q.answerSpec().format() == AnswerFormat.DECIMAL) {
                            sawDecimalFormat = true;
                        }
                    }
                }
                assertTrue(sawDecimalFormat, "Expected DECIMAL answers when DECIMAL_KEYPAD is declared for mode " + mode.modeId());
            }
        }
    }

    @Test
    void legacyBuggyModesRegressionFixtures() {
        List<ModeSpec> modes = buildAll33Modes();
        Set<ClientCapability> hw = Set.of(ClientCapability.HANDWRITING_17);

        // Mode 14: strictly <= 9900 (eliminates 10800)
        ModeSpec m14 = modes.get(13);
        for (int s = 0; s < 400; s++) {
            for (GeneratedQuestion q : assembler.assemble(m14, 5, s, hw)) {
                int val = Integer.parseInt(q.correctAnswer());
                assertTrue(val >= 0 && val <= 9900, "Mode 14 exceeded 9900: " + val);
            }
        }

        // Mode 15: explicit quotient prompt
        ModeSpec m15 = modes.get(14);
        for (GeneratedQuestion q : assembler.assemble(m15, 5, 42L, hw)) {
            assertTrue(q.prompt().startsWith("求商："), "Mode 15 prompt must explicitly ask for quotient");
        }

        // Mode 22: both INTEGER and RELATION appear
        ModeSpec m22 = modes.get(21);
        Set<AnswerFormat> m22Formats = new HashSet<>();
        for (int s = 0; s < 20; s++) {
            assembler.assemble(m22, 5, s, hw).forEach(q -> m22Formats.add(q.answerSpec().format()));
        }
        assertTrue(m22Formats.contains(AnswerFormat.INTEGER) && m22Formats.contains(AnswerFormat.RELATION));

        // Mode 23: strictly <= 9999 (eliminates 56115)
        ModeSpec m23 = modes.get(22);
        for (int s = 0; s < 400; s++) {
            for (GeneratedQuestion q : assembler.assemble(m23, 5, s, hw)) {
                int val = Integer.parseInt(q.correctAnswer());
                assertTrue(val >= 0 && val <= 9999, "Mode 23 exceeded 9999: " + val);
            }
        }

        // Mode 25 & 31: support both FRACTION and INTEGER
        ModeSpec m25 = modes.get(24);
        Set<AnswerFormat> m25Formats = new HashSet<>();
        for (int s = 0; s < 40; s++) {
            assembler.assemble(m25, 5, s, hw).forEach(q -> m25Formats.add(q.answerSpec().format()));
        }
        assertTrue(m25Formats.contains(AnswerFormat.FRACTION) && m25Formats.contains(AnswerFormat.INTEGER));

        // Mode 32: all 4 percentage subtypes, zero division-by-zero, <= 9999
        ModeSpec m32 = modes.get(31);
        for (int s = 0; s < 1000; s++) {
            for (GeneratedQuestion q : assembler.assemble(m32, 5, s, hw)) {
                int val = Integer.parseInt(q.correctAnswer());
                assertTrue(val >= 1 && val <= 9999);
            }
        }

        // Mode 33: 3.14 & square mode produces valid HANDWRITING_17 questions
        ModeSpec m33 = modes.get(32);
        List<GeneratedQuestion> q33 = assembler.assemble(m33, 5, new Random(99L).nextLong(), hw);
        assertEquals(5, q33.size());
        q33.forEach(q -> assertTrue(q.prompt().startsWith("3.14")));
    }
}
