package com.wages.payroll.money;

/**
 * Integer-only money maths (cents as {@code long}). No float/double, no BigDecimal.
 * Rounding is explicit HALF_UP and applied only at the final cent step.
 */
public final class Money {

    private Money() {
    }

    /** {@code round_half_up(numerator / denominator)} for numerator >= 0, denominator > 0. */
    public static long divideHalfUp(long numerator, long denominator) {
        if (numerator < 0 || denominator <= 0) {
            throw new IllegalArgumentException("divideHalfUp expects numerator >= 0 and denominator > 0");
        }
        long quotient = numerator / denominator;
        long remainder = numerator % denominator;
        return remainder * 2 >= denominator ? Math.addExact(quotient, 1) : quotient;
    }

    /** {@code round_half_up(cents * percent / 100)}, e.g. EPF 8% of basic. */
    public static long percentOf(long cents, int percent) {
        return divideHalfUp(Math.multiplyExact(cents, percent), 100);
    }

    /** Employer EPF 12% + ETF 3%, each rounded on its own as they are reported separately. */
    public static long employerStatutoryCents(long basicCents) {
        return percentOf(basicCents, 12) + percentOf(basicCents, 3);
    }
}
