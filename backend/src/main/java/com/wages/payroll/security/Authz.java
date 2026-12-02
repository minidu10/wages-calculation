package com.wages.payroll.security;

/**
 * {@code @PreAuthorize} expressions shared by controllers, so the role matrix lives in one place.
 * SYSTEM_ADMIN is deliberately absent from every payroll-data rule.
 */
public final class Authz {

    private Authz() {
    }

    public static final String ANY_USER = "isAuthenticated()";
    public static final String PAYROLL_USERS =
            "hasAnyRole('MAIN_HR','WAGES_MAKER','FINANCE_APPROVER','PLACE_MANAGER','TRANSPORT_MANAGER')";
    public static final String HEAD_OFFICE = "hasAnyRole('MAIN_HR','WAGES_MAKER','FINANCE_APPROVER')";
    /** Places, shift rules, holidays, vehicles. */
    public static final String MASTER_DATA_EDITORS = "hasAnyRole('MAIN_HR','WAGES_MAKER')";
    /** Employee master ("carder") and its PII. */
    public static final String HR = "hasRole('MAIN_HR')";
    public static final String EMPLOYEE_READERS =
            "hasAnyRole('MAIN_HR','WAGES_MAKER','FINANCE_APPROVER','PLACE_MANAGER','TRANSPORT_MANAGER')";
    public static final String VEHICLE_READERS =
            "hasAnyRole('MAIN_HR','WAGES_MAKER','FINANCE_APPROVER','TRANSPORT_MANAGER')";
    /** Maker: proposes rate versions. */
    public static final String RATE_MAKER = "hasRole('WAGES_MAKER')";
    /** Checker: approves / rejects rate versions. */
    public static final String RATE_CHECKER = "hasRole('FINANCE_APPROVER')";
}
