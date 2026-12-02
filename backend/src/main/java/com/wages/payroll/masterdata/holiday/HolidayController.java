package com.wages.payroll.masterdata.holiday;

import java.time.LocalDate;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.wages.payroll.api.error.ApiException;
import com.wages.payroll.common.PeriodLocks;
import com.wages.payroll.masterdata.Enums.HolidayType;
import com.wages.payroll.security.Authz;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Poya / public / mercantile holidays with an integer-fraction OT multiplier (default 2/1). */
@RestController
@RequestMapping("/api/v1/holidays")
public class HolidayController {

    public record HolidayRequest(
            @NotNull LocalDate holidayDate,
            @NotBlank @Size(max = 200) String name,
            @NotNull HolidayType holidayType,
            @NotNull @Min(1) @Max(100) Integer otMultiplierNum,
            @NotNull @Min(1) @Max(100) Integer otMultiplierDen) {
    }

    public record HolidayResponse(LocalDate holidayDate, String name, HolidayType holidayType,
                                  int otMultiplierNum, int otMultiplierDen, boolean editable) {
    }

    private final JdbcClient jdbc;
    private final PeriodLocks locks;

    public HolidayController(JdbcClient jdbc, PeriodLocks locks) {
        this.jdbc = jdbc;
        this.locks = locks;
    }

    @GetMapping
    @PreAuthorize(Authz.PAYROLL_USERS)
    @Transactional(readOnly = true)
    public List<HolidayResponse> list(@RequestParam int year) {
        return jdbc.sql("""
                        SELECT holiday_date, name, holiday_type, ot_multiplier_num, ot_multiplier_den
                        FROM holidays WHERE holiday_date >= make_date(:y, 1, 1) AND holiday_date < make_date(:y + 1, 1, 1)
                        ORDER BY holiday_date""")
                .param("y", year)
                .query((rs, n) -> {
                    LocalDate date = rs.getObject("holiday_date", LocalDate.class);
                    return new HolidayResponse(date, rs.getString("name"),
                            HolidayType.valueOf(rs.getString("holiday_type")),
                            rs.getInt("ot_multiplier_num"), rs.getInt("ot_multiplier_den"), locks.isOpen(date));
                })
                .list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Authz.MASTER_DATA_EDITORS)
    @Transactional
    public HolidayResponse create(@Valid @RequestBody HolidayRequest req) {
        requireOpen(req.holidayDate());
        jdbc.sql("""
                        INSERT INTO holidays (holiday_date, name, holiday_type, ot_multiplier_num, ot_multiplier_den)
                        VALUES (:d, :name, :type, :num, :den)""")
                .param("d", req.holidayDate()).param("name", req.name().strip())
                .param("type", req.holidayType().name())
                .param("num", req.otMultiplierNum()).param("den", req.otMultiplierDen())
                .update();
        return new HolidayResponse(req.holidayDate(), req.name().strip(), req.holidayType(),
                req.otMultiplierNum(), req.otMultiplierDen(), true);
    }

    @DeleteMapping("/{date}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(Authz.MASTER_DATA_EDITORS)
    @Transactional
    public void delete(@PathVariable LocalDate date) {
        requireOpen(date);
        if (jdbc.sql("DELETE FROM holidays WHERE holiday_date = :d").param("d", date).update() == 0) {
            throw ApiException.notFound("Holiday", date);
        }
    }

    private void requireOpen(LocalDate date) {
        if (!locks.isOpen(date)) {
            throw ApiException.conflict("Holiday " + date + " falls inside a locked payroll period (" + locks.describeLock() + ")");
        }
    }
}
