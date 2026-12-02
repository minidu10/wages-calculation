package com.wages.payroll.common;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** "Today" for business rules is the work date in the company's time zone, not the server's. */
@Component
public class BusinessClock {

    private final Clock clock;

    public BusinessClock(@Value("${payroll.business-zone:Asia/Colombo}") String zone) {
        this.clock = Clock.system(ZoneId.of(zone));
    }

    public LocalDate today() {
        return LocalDate.now(clock);
    }

    public Instant now() {
        return clock.instant();
    }
}
