package com.wages.payroll.masterdata;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.jayway.jsonpath.JsonPath;
import com.wages.payroll.support.AbstractIntegrationTest;
import com.wages.payroll.support.Fixtures;

class MasterDataApiIntegrationTest extends AbstractIntegrationTest {

    private final String hr = JWT.token("hr.it").roles("MAIN_HR").bearer();
    private final String maker = JWT.token("wages.it").roles("WAGES_MAKER").bearer();
    private final String finance = JWT.token("finance.it").roles("FINANCE_APPROVER").bearer();
    private final String admin = JWT.token("admin.it").roles("SYSTEM_ADMIN").bearer();
    private final String pm = JWT.token("pm.it").roles("PLACE_MANAGER").placeId(1).bearer();

    private ResultActions call(MockHttpServletRequestBuilder req, String token) throws Exception {
        return mockMvc.perform(req.header(HttpHeaders.AUTHORIZATION, token));
    }

    private ResultActions send(MockHttpServletRequestBuilder req, String token, String json) throws Exception {
        return call(req.contentType(MediaType.APPLICATION_JSON).content(json), token);
    }

    private long createPlace(String code, String mode) throws Exception {
        String body = send(post("/api/v1/places"), hr, """
                {"code":"%s","name":"Place %s","costMode":"%s"}""".formatted(code, code, mode))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    // ------------------------------------------------------------------ places

    @Test
    void placesAreEditableByHrAndWagesMakerOnly() throws Exception {
        String code = Fixtures.uniqueCode("PL");
        long id = createPlace(code, "ADDITIVE");

        send(put("/api/v1/places/" + id), maker, """
                {"code":"%s","name":"Renamed","costMode":"COST_INCLUSIVE"}""".formatted(code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Renamed"))
                .andExpect(jsonPath("$.costMode").value("COST_INCLUSIVE"));

        for (String token : new String[]{finance, admin, pm}) {
            send(post("/api/v1/places"), token, """
                    {"code":"%s","name":"x","costMode":"ADDITIVE"}""".formatted(Fixtures.uniqueCode("PL")))
                    .andExpect(status().isForbidden());
        }
        call(get("/api/v1/places/" + id), pm).andExpect(status().isOk());
    }

    @Test
    void placeCodeIsValidatedUniqueAndImmutable() throws Exception {
        String code = Fixtures.uniqueCode("PL");
        long id = createPlace(code, "ADDITIVE");
        send(post("/api/v1/places"), hr, """
                {"code":"%s","name":"dup","costMode":"ADDITIVE"}""".formatted(code))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.constraint").value("places_code_key"));
        send(post("/api/v1/places"), hr, """
                {"code":"bad code!","name":"x","costMode":"ADDITIVE"}""")
                .andExpect(status().isBadRequest());
        send(put("/api/v1/places/" + id), hr, """
                {"code":"OTHER","name":"x","costMode":"ADDITIVE"}""")
                .andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------------ shift rules

    @Test
    void shiftRulesValidateWindowsAndProtectLockedHistory() throws Exception {
        long place = createPlace(Fixtures.uniqueCode("SR"), "ADDITIVE");
        LocalDate lockedDay = Fixtures.uniqueDate();
        String base = "/api/v1/places/" + place + "/shift-rules";

        // 08:00-17:00 with 1h unpaid lunch
        String body = send(post(base), hr, """
                {"shiftCode":"DAY","startSec":28800,"endSec":61200,"unpaidBreakSec":3600,
                 "autoCutBufferSec":1800,"effectiveFrom":"%s"}""".formatted(lockedDay))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.editable").value(true))
                .andReturn().getResponse().getContentAsString();
        long ruleId = ((Number) JsonPath.read(body, "$.id")).longValue();

        // end before start, break longer than shift
        send(post(base), hr, """
                {"shiftCode":"BAD","startSec":61200,"endSec":28800,"unpaidBreakSec":0,"autoCutBufferSec":0,
                 "effectiveFrom":"2099-01-01"}""").andExpect(status().isBadRequest());
        send(post(base), hr, """
                {"shiftCode":"BAD","startSec":28800,"endSec":32400,"unpaidBreakSec":3600,"autoCutBufferSec":0,
                 "effectiveFrom":"2099-01-01"}""").andExpect(status().isBadRequest());
        // night shift 22:00 -> 06:00 is stored normalised (+86400)
        send(post(base), hr, """
                {"shiftCode":"NIGHT","startSec":79200,"endSec":108000,"unpaidBreakSec":1800,"autoCutBufferSec":1800,
                 "effectiveFrom":"2099-01-01"}""").andExpect(status().isCreated());

        // Lock a payroll period covering that day: the rule becomes history. (Locks are permanent by
        // design; fixture dates are in 2001-2002, so tests using later dates are unaffected.)
        long period = new Fixtures(ownerJdbc()).openDailyPeriod(lockedDay);
        ownerJdbc().update("UPDATE payroll_periods SET status='LOCKED', locked_by='it', locked_at=now() WHERE id=?", period);
        send(put(base + "/" + ruleId), hr, """
                {"shiftCode":"DAY","startSec":28800,"endSec":64800,"unpaidBreakSec":3600,
                 "autoCutBufferSec":1800,"effectiveFrom":"%s"}""".formatted(lockedDay))
                .andExpect(status().isConflict());
        call(delete(base + "/" + ruleId), hr).andExpect(status().isConflict());
    }

    // ------------------------------------------------------------------ vehicles & holidays

    @Test
    void vehiclesNormaliseRegistrationAndRestrictWriters() throws Exception {
        String reg = "lq " + (1000 + (int) (Math.random() * 8000));
        send(post("/api/v1/vehicles"), maker, """
                {"regNo":"%s","vehicleClass":"LQ","modelCode":"2020","dryKgCap":3500,"wetLiterCap":54000}"""
                .formatted(reg))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.regNo").value(reg.toUpperCase()));
        send(post("/api/v1/vehicles"), maker, """
                {"regNo":"%s","vehicleClass":"LQ"}""".formatted(reg.toUpperCase()))
                .andExpect(status().isConflict());
        call(get("/api/v1/vehicles"), JWT.token("tm").roles("TRANSPORT_MANAGER").placeId(1).bearer())
                .andExpect(status().isOk());
        call(get("/api/v1/vehicles"), pm).andExpect(status().isForbidden());
        send(post("/api/v1/vehicles"), JWT.token("tm").roles("TRANSPORT_MANAGER").bearer(), """
                {"regNo":"LP 1","vehicleClass":"LP"}""").andExpect(status().isForbidden());
    }

    @Test
    void holidaysCarryAnIntegerFractionMultiplier() throws Exception {
        LocalDate day = LocalDate.of(2099, 5, 12);
        send(post("/api/v1/holidays"), hr, """
                {"holidayDate":"%s","name":"Vesak Poya","holidayType":"POYA","otMultiplierNum":2,"otMultiplierDen":1}"""
                .formatted(day)).andExpect(status().isCreated());
        call(get("/api/v1/holidays?year=2099"), maker)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.holidayDate=='2099-05-12')].otMultiplierNum").value(2));
        call(delete("/api/v1/holidays/" + day), hr).andExpect(status().isNoContent());
        call(delete("/api/v1/holidays/" + day), hr).andExpect(status().isNotFound());
    }

    @Test
    void systemAdminHasNoPayrollMasterDataAccessBeyondPlaces() throws Exception {
        call(get("/api/v1/places"), admin).andExpect(status().isOk());
        call(get("/api/v1/employees"), admin).andExpect(status().isForbidden());
        call(get("/api/v1/vehicles"), admin).andExpect(status().isForbidden());
        call(get("/api/v1/rates/job"), admin).andExpect(status().isForbidden());
        call(get("/api/v1/holidays?year=2026"), admin).andExpect(status().isForbidden());
    }
}
