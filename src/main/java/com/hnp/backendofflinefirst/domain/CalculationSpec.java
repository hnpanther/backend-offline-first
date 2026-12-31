package com.hnp.backendofflinefirst.domain;

import com.hnp.backendofflinefirst.entity.FieldDefinition;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The formula of a calculated field — {@code validation.calculation} (roadmap §64 D2).
 *
 * <pre>{"v": 1, "op": "subtract", "scale": 2,
 *  "operands": [{"field": "p_out"}, {"field": "p_in"}]}
 * {"v": 1, "op": "multiply", "scale": 1,
 *  "operands": [{"field": "flow"}, {"const": "1.5"}]}
 * {"v": 2, "op": "grouped", "scale": 2, "expr": {"op": "multiply", "operands": [
 *   {"group": {"op": "average", "operands": [{"field": "t1"}, {"field": "t2"}, {"field": "t3"}],
 *              "skipEmpty": true, "minAnswered": 2}},
 *   {"field": "factor"}]}}</pre>
 *
 * <p>A closed list of operations and operands, never an expression: three clients would otherwise
 * need one parser. An operand is a {@code number} field of the <b>same owner</b> — the same
 * class (or asset), the same round's questions, the same form header, or the same line row — or a
 * constant, or a <b>group</b> (roadmap §85): one more operation over fields and constants, one level
 * deep, because that is what a person can still read in one sentence. Never another calculated field, another row, another asset, another filing or history.
 *
 * <p>A formula without a group and without «leave out empty inputs» is always written in the first
 * form, so what was stored before §85 keeps its text and its hash. The second form's outer operation
 * is a word an older tablet does not know: it shows no preview and still delivers its work.
 *
 * <p>The formula is frozen with the field: into a round's snapshot when the round is raised, into
 * a form's schema version when it is published. Editing it changes the next round, never this one.
 */
public final class CalculationSpec {

    public static final String DATA_TYPE = "calculated";
    public static final String VALIDATION_KEY = "calculation";
    public static final String TYPE_VALUE = "calculated";
    public static final int MAX_OPERANDS = 8;
    /** The editor has a place for each, so every stored formula can be edited again. */
    public static final int MAX_GROUPS = 3;
    /** The outer operation of the second form. */
    public static final String GROUPED = "grouped";

    public enum Op {
        SUM("جمع"), SUBTRACT("تفریق"), MULTIPLY("ضرب"), DIVIDE("تقسیم"), MIN("کمینه"), MAX("بیشینه"),
        AVERAGE("میانگین");

        private final String labelFa;

        Op(String labelFa) {
            this.labelFa = labelFa;
        }

        public String labelFa() {
            return labelFa;
        }

        public String code() {
            return name().toLowerCase(Locale.ROOT);
        }

        public boolean exactlyTwo() {
            return this == SUBTRACT || this == DIVIDE;
        }

        /** An average of the thermometers that were read makes sense; a sum of some of the parts does not. */
        public boolean maySkipEmpty() {
            return this == MIN || this == MAX || this == AVERAGE;
        }

        public static Op parse(Object raw) {
            if (raw == null) return null;
            try {
                return Op.valueOf(String.valueOf(raw).trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }

    /** Why a calculated value is unavailable. Stored, so the reader can say which. */
    public enum Reason {
        MISSING_OPERAND("ورودی ناقص"),
        INVALID_OPERAND("ورودی نامعتبر"),
        DIVIDE_BY_ZERO("تقسیم بر صفر"),
        OVERFLOW("عدد بیش از حد بزرگ");

        private final String labelFa;

        Reason(String labelFa) {
            this.labelFa = labelFa;
        }

        public String labelFa() {
            return labelFa;
        }
    }

    /**
     * One operation over its operands: the formula itself, or a group inside it.
     *
     * @param minAnswered how many inputs must be answered when empty ones are left out; null when
     *                    every input must be answered, which is the rule unless somebody ticks it
     */
    public record Expr(Op op, List<Operand> operands, Integer minAnswered) {
        public Expr {
            operands = List.copyOf(operands);
        }

        List<String> fieldKeys() {
            return operands.stream().flatMap(o -> o.isGroup() ? o.group().fieldKeys().stream()
                    : o.isField() ? java.util.stream.Stream.of(o.field()) : java.util.stream.Stream.empty()).toList();
        }

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("op", op.code());
            m.put("operands", operands.stream().map(Operand::toMap).toList());
            if (minAnswered != null) {
                m.put("skipEmpty", true);
                m.put("minAnswered", minAnswered);
            }
            return m;
        }

        private String canonical() {
            StringBuilder out = new StringBuilder(op.code());
            if (minAnswered != null) out.append(">=").append(minAnswered);
            for (Operand o : operands) out.append('|').append(o.canonical());
            return out.toString();
        }
    }

    /** One operand: a field key, a constant or a group — exactly one of them. */
    public record Operand(String field, BigDecimal constant, Expr group) {
        public boolean isField() {
            return field != null;
        }

        public boolean isGroup() {
            return group != null;
        }

        private String canonical() {
            return isGroup() ? "g:(" + group.canonical() + ")"
                    : isField() ? "f:" + field : "c:" + constant.toPlainString();
        }

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            if (group != null) m.put("group", group.toMap());
            else if (field != null) m.put("field", field);
            else m.put("const", constant.toPlainString());
            return m;
        }
    }

    private final Expr expr;
    private final int scale;

    private CalculationSpec(Expr expr, int scale) {
        this.expr = expr;
        this.scale = scale;
    }

    public Expr expr() {
        return expr;
    }

    public Op op() {
        return expr.op();
    }

    public List<Operand> operands() {
        return expr.operands();
    }

    private boolean isPlain() {
        return expr.minAnswered() == null && expr.operands().stream().noneMatch(Operand::isGroup);
    }

    public int scale() {
        return scale;
    }

    /** Every field the formula reads, inside its groups too. */
    public List<String> fieldKeys() {
        return expr.fieldKeys();
    }

    public static boolean isCalculated(String dataType) {
        return dataType != null && DATA_TYPE.equalsIgnoreCase(dataType.trim());
    }

    public static boolean isCalculated(FieldDefinition def) {
        return def != null && isCalculated(def.getDataType());
    }

    /**
     * The spec this definition carries, or null when it carries none or a malformed one. A reader
     * never throws: a malformed frozen formula yields no value, never an error page.
     */
    public static CalculationSpec of(FieldDefinition def) {
        if (def == null || def.getValidation() == null) return null;
        try {
            return parse(def.getValidation().get(VALIDATION_KEY));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Reads {@code validation.calculation}. Strict: anything it does not understand is refused,
     * because the write path ({@link #validateFor}) is the only gate and a reader trusts it.
     */
    public static CalculationSpec parse(Object raw) {
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("A calculated field needs a formula.");
        }
        Object version = map.get("v");
        boolean grouped = GROUPED.equals(map.get("op"));
        if (version != null && !(grouped ? "2" : "1").equals(String.valueOf(version).trim())) {
            throw new IllegalArgumentException("Unknown formula version.");
        }
        Expr expr = parseExpr(grouped ? map.get("expr") : map, grouped, grouped);
        if (expr.operands().stream().filter(Operand::isGroup).count() > MAX_GROUPS) {
            throw new IllegalArgumentException("A formula takes at most three groups.");
        }
        if (expr.fieldKeys().isEmpty()) {
            throw new IllegalArgumentException("A formula needs at least one field; constants alone are not a reading.");
        }
        return new CalculationSpec(expr, parseScale(map.get("scale")));
    }

    /**
     * @param second     whether this is the second form, which knows «leave out empty inputs»
     * @param mayGroup   whether an operand here may be a group; never inside one
     */
    private static Expr parseExpr(Object raw, boolean second, boolean mayGroup) {
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("A calculated field needs a formula.");
        }
        Op op = Op.parse(map.get("op"));
        if (op == null) {
            throw new IllegalArgumentException("A calculated field needs one of: sum, subtract, multiply, divide, min, max, average.");
        }
        Object rawOperands = map.get("operands");
        if (!(rawOperands instanceof Collection<?> list)) {
            throw new IllegalArgumentException("A calculated field needs its operands.");
        }
        List<Operand> operands = new ArrayList<>();
        for (Object item : list) {
            operands.add(parseOperand(item, mayGroup));
        }
        if (op.exactlyTwo() && operands.size() != 2) {
            throw new IllegalArgumentException("Subtract and divide take exactly two operands.");
        }
        if (operands.size() < 2 || operands.size() > MAX_OPERANDS) {
            throw new IllegalArgumentException("A formula takes two to eight operands.");
        }
        return new Expr(op, operands, second ? parseMinAnswered(map, op, operands) : null);
    }

    private static Integer parseMinAnswered(Map<?, ?> map, Op op, List<Operand> operands) {
        if (!Boolean.TRUE.equals(map.get("skipEmpty"))) return null;
        if (!op.maySkipEmpty()) {
            throw new IllegalArgumentException("Only an average, a minimum or a maximum can leave out empty inputs.");
        }
        long inputs = operands.stream().filter(o -> o.isField() || o.isGroup()).count();
        String typed = map.get("minAnswered") == null ? ""
                : CalculationArithmetic.normaliseDigits(String.valueOf(map.get("minAnswered")));
        int enough = typed.matches("\\d") ? typed.charAt(0) - '0' : 0;
        if (enough < 1 || enough > inputs) {
            throw new IllegalArgumentException(
                    "Say how many answers are enough: at least one and at most the number of inputs.");
        }
        return enough;
    }

    private static int parseScale(Object raw) {
        if (raw == null || String.valueOf(raw).isBlank()) return 2;
        try {
            int scale = Integer.parseInt(String.valueOf(raw).trim());
            if (scale < 0 || scale > CalculationArithmetic.MAX_SCALE) {
                throw new IllegalArgumentException("Decimals must be between 0 and 6.");
            }
            return scale;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Decimals must be between 0 and 6.");
        }
    }

    private static Operand parseOperand(Object item, boolean mayGroup) {
        // A bare string is a field key, the shape roadmap §64 D2 first wrote down.
        if (item instanceof String key) {
            return fieldOperand(key);
        }
        if (!(item instanceof Map<?, ?> m)) {
            throw new IllegalArgumentException("An operand is a field or a constant.");
        }
        if (m.get("group") != null) {
            if (!mayGroup) {
                throw new IllegalArgumentException("A group cannot hold another group.");
            }
            return new Operand(null, null, parseExpr(m.get("group"), true, false));
        }
        Object field = m.get("field");
        Object constant = m.get("const");
        if (field != null && constant == null) {
            return fieldOperand(String.valueOf(field));
        }
        if (constant != null && field == null) {
            BigDecimal value = CalculationArithmetic.parseOperand(
                    constant instanceof String s ? s : String.valueOf(constant));
            if (value == null) {
                throw new IllegalArgumentException(
                        "A constant must be a number of at most 15 digits and 6 decimals.");
            }
            return new Operand(null, value, null);
        }
        throw new IllegalArgumentException("An operand is a field or a constant.");
    }

    private static Operand fieldOperand(String key) {
        String trimmed = key == null ? "" : key.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("An operand names a field.");
        }
        return new Operand(trimmed, null, null);
    }

    /**
     * Refuses a formula whose fields are not {@code number} fields among {@code siblings} — the
     * other fields of the same owner — or that names itself.
     */
    public void validateFor(String ownKey, Collection<FieldDefinition> siblings) {
        Map<String, String> typeByKey = new LinkedHashMap<>();
        if (siblings != null) {
            for (FieldDefinition def : siblings) {
                if (def != null && def.getKey() != null && !def.isDeleted()) typeByKey.put(def.getKey(), def.getDataType());
            }
        }
        validateForTypes(ownKey, typeByKey);
    }

    /**
     * As {@link #validateFor}, for an editor whose fields are not {@link FieldDefinition}s.
     *
     * @param typeByKey the data type of every active field of the same owner, by key
     */
    public void validateForTypes(String ownKey, Map<String, String> typeByKey) {
        for (String key : fieldKeys()) {
            if (key.equals(ownKey)) {
                throw new IllegalArgumentException("A calculated field cannot use itself.");
            }
            String type = typeByKey == null ? null : typeByKey.get(key);
            if (type == null) {
                throw new IllegalArgumentException("Formula field not found: " + key);
            }
            if (!"number".equalsIgnoreCase(type.trim())) {
                throw new IllegalArgumentException("A formula may only use number fields: " + key);
            }
        }
    }

    /** The stored form, written back into {@code validation.calculation} on every save. */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        if (!isPlain()) {
            m.put("v", 2);
            m.put("op", GROUPED);
            m.put("scale", scale);
            m.put("expr", expr.toMap());
            return m;
        }
        m.put("v", 1);
        m.put("op", op().code());
        m.put("scale", scale);
        m.put("operands", operands().stream().map(Operand::toMap).toList());
        return m;
    }

    /** SHA-256 of the canonical formula, stored beside each value it produced. */
    public String hash() {
        StringBuilder canonical = new StringBuilder();
        if (isPlain()) {
            canonical.append("v1|").append(op().code()).append('|').append(scale);
            for (Operand o : operands()) canonical.append('|').append(o.canonical());
        } else {
            canonical.append("v2|").append(scale).append('|').append(expr.canonical());
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return "sha256:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** «اختلاف فشار = فشار خروجی − فشار ورودی», for the editor and the field list. */
    public String sentenceFa(String ownLabel, Map<String, String> labelsByKey) {
        return (ownLabel == null ? "" : ownLabel + " = ") + sentenceFa(expr, labelsByKey);
    }

    private static String sentenceFa(Expr expr, Map<String, String> labelsByKey) {
        String joiner = switch (expr.op()) {
            case SUM -> " + ";
            case SUBTRACT -> " − ";
            case MULTIPLY -> " × ";
            case DIVIDE -> " ÷ ";
            case MIN, MAX, AVERAGE -> "، ";
        };
        List<String> parts = new ArrayList<>();
        for (Operand o : expr.operands()) {
            if (o.isGroup()) {
                String group = sentenceFa(o.group(), labelsByKey);
                parts.add(o.group().op().maySkipEmpty() ? group : "(" + group + ")");
            } else {
                parts.add(o.isField()
                        ? labelsByKey.getOrDefault(o.field(), o.field())
                        : o.constant().toPlainString());
            }
        }
        String body = String.join(joiner, parts);
        if (!expr.op().maySkipEmpty()) return body;
        String least = expr.minAnswered() == null ? "" : "؛ دست‌کم " + expr.minAnswered() + " پاسخ";
        return expr.op().labelFa() + "(" + body + least + ")";
    }
}
