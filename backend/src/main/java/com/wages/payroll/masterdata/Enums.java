package com.wages.payroll.masterdata;

/** Closed vocabularies mirrored from the database CHECK constraints. */
public final class Enums {

    private Enums() {
    }

    /** ADDITIVE: gross = basic + allowance, employer 12%+3% on top. COST_INCLUSIVE: target cost includes them. */
    public enum CostMode { ADDITIVE, COST_INCLUSIVE }

    public enum PayCycle { DAILY, WEEKLY, MONTHLY }

    public enum VehicleClass { LQ, LP, LN_LJ }

    public enum HolidayType { POYA, PUBLIC, MERCANTILE, COMPANY }

    public enum ApprovalStatus { PENDING, APPROVED, REJECTED }

    public enum TransportPayStructure {
        WEIGHT_VOLUME, FIXED_ROUTE_DUTY, UNIT_LOAD, WAITING_TIME, MEAL_BATA, HELPER_FACTORY_FALLBACK, MONTHLY_FIXED
    }

    public enum TransportUnit {
        KG, LITER, TRIP, DUTY_8H, HOUR, TRACTOR_LOAD, PALLET, HUSK, BAG, PIECE,
        BATA_MORNING, BATA_LUNCH, BATA_DINNER, BATA_AFTER_9PM, DAY, MONTH
    }

    public enum Material { DRY, WET }

    public enum CrewRole { DRIVER, HELPER, CREW_POOL }

    public enum ExtraWorkPayType { TEAM_POOL, PIECE_RATE, HOURLY }
}
