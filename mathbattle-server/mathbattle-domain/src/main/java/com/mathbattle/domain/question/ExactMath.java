package com.mathbattle.domain.question;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class ExactMath {
    private ExactMath() {
    }

    public static String formatDecimal(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        if (stripped.scale() < 0) {
            stripped = stripped.setScale(0);
        }
        return stripped.toPlainString();
    }

    public static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >>> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static final class Rational implements Comparable<Rational> {
        private final BigInteger numerator;
        private final BigInteger denominator;

        private Rational(BigInteger numerator, BigInteger denominator) {
            if (denominator.signum() == 0) {
                throw new ArithmeticException("Denominator cannot be zero");
            }
            if (denominator.signum() < 0) {
                numerator = numerator.negate();
                denominator = denominator.negate();
            }
            if (numerator.signum() == 0) {
                this.numerator = BigInteger.ZERO;
                this.denominator = BigInteger.ONE;
            } else {
                BigInteger gcd = numerator.abs().gcd(denominator);
                this.numerator = numerator.divide(gcd);
                this.denominator = denominator.divide(gcd);
            }
        }

        public static Rational of(long n, long d) {
            return new Rational(BigInteger.valueOf(n), BigInteger.valueOf(d));
        }

        public static Rational of(BigInteger n, BigInteger d) {
            return new Rational(n, d);
        }

        public static Rational ofInt(long n) {
            return new Rational(BigInteger.valueOf(n), BigInteger.ONE);
        }

        public static Rational parse(String s) {
            String trimmed = s.trim();
            int slash = trimmed.indexOf('/');
            if (slash < 0) {
                return new Rational(new BigInteger(trimmed), BigInteger.ONE);
            }
            BigInteger n = new BigInteger(trimmed.substring(0, slash).trim());
            BigInteger d = new BigInteger(trimmed.substring(slash + 1).trim());
            return new Rational(n, d);
        }

        public BigInteger numerator() {
            return numerator;
        }

        public BigInteger denominator() {
            return denominator;
        }

        public boolean isInteger() {
            return denominator.equals(BigInteger.ONE);
        }

        public boolean isNonNegative() {
            return numerator.signum() >= 0;
        }

        public boolean isPositive() {
            return numerator.signum() > 0;
        }

        public Rational add(Rational other) {
            return new Rational(
                    numerator.multiply(other.denominator).add(other.numerator.multiply(denominator)),
                    denominator.multiply(other.denominator)
            );
        }

        public Rational subtract(Rational other) {
            return new Rational(
                    numerator.multiply(other.denominator).subtract(other.numerator.multiply(denominator)),
                    denominator.multiply(other.denominator)
            );
        }

        public Rational multiply(Rational other) {
            return new Rational(
                    numerator.multiply(other.numerator),
                    denominator.multiply(other.denominator)
            );
        }

        public Rational divide(Rational other) {
            if (other.numerator.signum() == 0) {
                throw new ArithmeticException("Division by zero rational");
            }
            return new Rational(
                    numerator.multiply(other.denominator),
                    denominator.multiply(other.numerator)
            );
        }

        @Override
        public int compareTo(Rational other) {
            return numerator.multiply(other.denominator).compareTo(other.numerator.multiply(denominator));
        }

        public String toDisplayString() {
            return isInteger() ? numerator.toString() : numerator + "/" + denominator;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Rational rational)) return false;
            return numerator.equals(rational.numerator) && denominator.equals(rational.denominator);
        }

        @Override
        public int hashCode() {
            return Objects.hash(numerator, denominator);
        }
    }

    public enum Op {
        ADD("+"),
        SUB("-"),
        MUL("×"),
        DIV("÷");

        private final String symbol;

        Op(String symbol) {
            this.symbol = symbol;
        }

        public String symbol() {
            return symbol;
        }
    }

    /**
     * Bounded exact arithmetic expression evaluator supporting + - * / precedence
     * without floating point arithmetic or silent truncation.
     */
    public record MixedExpression(List<Integer> operands, List<Op> operators) {
        public MixedExpression {
            if (operands == null || operators == null || operands.size() != operators.size() + 1 || operands.isEmpty()) {
                throw new IllegalArgumentException("Invalid expression arity");
            }
            operands = List.copyOf(operands);
            operators = List.copyOf(operators);
        }

        public int evaluateExactNonNegativeInt() {
            List<Rational> terms = new ArrayList<>();
            List<Op> addSubOps = new ArrayList<>();

            Rational current = Rational.ofInt(operands.get(0));
            for (int i = 0; i < operators.size(); i++) {
                Op op = operators.get(i);
                int rhs = operands.get(i + 1);
                if (op == Op.MUL) {
                    current = current.multiply(Rational.ofInt(rhs));
                } else if (op == Op.DIV) {
                    if (rhs == 0 || !current.isInteger() || current.numerator().intValueExact() % rhs != 0) {
                        throw new ArithmeticException("Non-exact division in mixed expression");
                    }
                    current = current.divide(Rational.ofInt(rhs));
                } else {
                    terms.add(current);
                    addSubOps.add(op);
                    current = Rational.ofInt(rhs);
                }
            }
            terms.add(current);

            Rational total = terms.get(0);
            for (int i = 0; i < addSubOps.size(); i++) {
                total = addSubOps.get(i) == Op.ADD
                        ? total.add(terms.get(i + 1))
                        : total.subtract(terms.get(i + 1));
                if (!total.isNonNegative()) {
                    throw new ArithmeticException("Negative intermediate result in mixed expression");
                }
            }
            if (!total.isInteger() || !total.isNonNegative()) {
                throw new ArithmeticException("Result is not a non-negative integer");
            }
            return total.numerator().intValueExact();
        }

        public String formatPrompt() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < operands.size(); i++) {
                sb.append(operands.get(i));
                if (i < operators.size()) {
                    sb.append(' ').append(operators.get(i).symbol()).append(' ');
                }
            }
            sb.append(" = {BANK}");
            return sb.toString();
        }
    }
}
