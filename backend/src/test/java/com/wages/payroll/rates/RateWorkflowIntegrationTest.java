package com.wages.payroll.rates;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.jayway.jsonpath.JsonPath;
import com.wages.payroll.support.AbstractIntegrationTest;
import com.wages.payroll.support.Fixtures;

class RateWorkflowIntegrationTest extends AbstractIntegrationTest {

    private final String maker = JWT.token("wages.maker").roles("WAGES_MAKER").bearer();
    private final String otherMaker = JWT.token("wages.other").roles("WAGES_MAKER").bearer();
    private final String checker = JWT.token("finance.checker").roles("FINANCE_APPROVER").bearer();
    private final String hr = JWT.token("hr.rates").roles("MAIN_HR").bearer();

    private long place;
    private LocalDate effective;

    @BeforeEach
    void setUp() {
        place = new Fixtures(ownerJdbc()).place("ADDITIVE");
        // Far from fixture dates (2001-2002), which may contain permanently locked periods.
        effective = LocalDate.of(2030, 1, 1).plusDays(Fixtures.uniqueDate().getDayOfYear());
    }

    private ResultActions send(MockHttpServletRequestBuilder req, String token, String json) throws Exception {
        return mockMvc.perform(req.header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String jobRate(String code, long full, long allowance, LocalDate from, Integer rowVersion) {
        return """
                {"jobCode":"%s","placeId":%d,"sectionTimerGroup":"MACHINE","description":"Machine operator",
                 "basicCents":120000,"allowanceCents":%d,"fullDailyCents":%d,"costMode":"ADDITIVE",
                 "effectiveFrom":"%s","rowVersion":%s}""".formatted(code, place, allowance, full, from, rowVersion);
    }

    private long propose(String code) throws Exception {
        String body = send(post("/api/v1/rates/job"), maker, jobRate(code, 208_000, 88_000, effective, null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.review.status").value("PENDING"))
                .andExpect(jsonPath("$.review.proposedBy").value("wages.maker"))
                .andExpect(jsonPath("$.review.rowVersion").value(0))
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private static String decision(int rowVersion, String note) {
        return note == null ? "{\"rowVersion\":%d}".formatted(rowVersion)
                : "{\"rowVersion\":%d,\"note\":\"%s\"}".formatted(rowVersion, note);
    }

    @Test
    void fullMakerCheckerLifecycle() throws Exception {
        long id = propose(Fixtures.uniqueCode("LWAGP"));

        // maker revises (rowVersion 0 -> 1)
        send(put("/api/v1/rates/job/" + id), maker, jobRate("LWAGP001", 213_000, 93_000, effective, 0))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fullDailyCents").value(213_000))
                .andExpect(jsonPath("$.review.rowVersion").value(1));

        // checker approving the version they saw before the revision is refused (bait-and-switch guard)
        send(post("/api/v1/rates/job/" + id + "/approve"), checker, decision(0, null))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(Matchers.containsString("changed after you opened it")));

        send(post("/api/v1/rates/job/" + id + "/approve"), checker, decision(1, "Checked against workbook"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.review.status").value("APPROVED"))
                .andExpect(jsonPath("$.review.reviewedBy").value("finance.checker"))
                .andExpect(jsonPath("$.review.reviewNote").value("Checked against workbook"));

        // approved = frozen
        send(put("/api/v1/rates/job/" + id), maker, jobRate("LWAGP001", 208_000, 88_000, effective, 2))
                .andExpect(status().isConflict());
        mockMvc.perform(delete("/api/v1/rates/job/" + id + "?rowVersion=2").header(HttpHeaders.AUTHORIZATION, maker))
                .andExpect(status().isConflict());
        send(post("/api/v1/rates/job/" + id + "/reject"), checker, decision(2, "too late now"))
                .andExpect(status().isConflict());
    }

    @Test
    void separationOfDuties() throws Exception {
        long id = propose(Fixtures.uniqueCode("LWAGP"));

        // makers cannot approve; HR cannot propose or approve
        send(post("/api/v1/rates/job/" + id + "/approve"), maker, decision(0, null)).andExpect(status().isForbidden());
        send(post("/api/v1/rates/job/" + id + "/approve"), hr, decision(0, null)).andExpect(status().isForbidden());
        send(post("/api/v1/rates/job"), hr, jobRate("LWAGP001", 208_000, 88_000, effective, null))
                .andExpect(status().isForbidden());
        // another maker cannot edit or withdraw someone else's proposal
        send(put("/api/v1/rates/job/" + id), otherMaker, jobRate("LWAGP001", 208_000, 88_000, effective, 0))
                .andExpect(status().isForbidden());

        // a single account holding BOTH roles still cannot approve its own proposal
        String both = JWT.token("wages.maker").roles("WAGES_MAKER", "FINANCE_APPROVER").bearer();
        send(post("/api/v1/rates/job/" + id + "/approve"), both, decision(0, null))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value(Matchers.containsString("Maker-Checker")));
    }

    @Test
    void rejectionNeedsAReasonAndWithdrawalRemovesTheProposal() throws Exception {
        long rejected = propose(Fixtures.uniqueCode("LWAGP"));
        send(post("/api/v1/rates/job/" + rejected + "/reject"), checker, decision(0, null))
                .andExpect(status().isBadRequest());
        send(post("/api/v1/rates/job/" + rejected + "/reject"), checker, decision(0, "Allowance does not match HR memo"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.review.status").value("REJECTED"));

        long withdrawn = propose(Fixtures.uniqueCode("LWAGP"));
        mockMvc.perform(delete("/api/v1/rates/job/" + withdrawn + "?rowVersion=0").header(HttpHeaders.AUTHORIZATION, maker))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/v1/rates/job/" + withdrawn).header(HttpHeaders.AUTHORIZATION, checker))
                .andExpect(status().isNotFound());
    }

    @Test
    void costModeArithmeticIsValidated() throws Exception {
        send(post("/api/v1/rates/job"), maker, jobRate("LWAGP001", 208_100, 88_000, effective, null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(Matchers.containsString("208000")));
    }

    @Test
    void ratesCannotTakeEffectInsideALockedPeriod() throws Exception {
        LocalDate lockedDay = Fixtures.uniqueDate();
        long period = new Fixtures(ownerJdbc()).openDailyPeriod(lockedDay);
        ownerJdbc().update("UPDATE payroll_periods SET status='LOCKED', locked_by='it', locked_at=now() WHERE id=?", period);

        send(post("/api/v1/rates/job"), maker, jobRate("LWAGP001", 208_000, 88_000, lockedDay, null))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(Matchers.containsString("locked")));
    }

    @Test
    void listingFiltersByStatusForTheApprovalQueue() throws Exception {
        String code = Fixtures.uniqueCode("LWQ");
        propose(code);
        mockMvc.perform(get("/api/v1/rates/job?status=PENDING&code=" + code).header(HttpHeaders.AUTHORIZATION, checker))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mockMvc.perform(get("/api/v1/rates/job?status=APPROVED&code=" + code).header(HttpHeaders.AUTHORIZATION, checker))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    // ------------------------------------------------------------------ transport & extra work shapes

    @Test
    void transportRatesStoreReducedIntegerFractions() throws Exception {
        // BGT30 wet transport Sankapala -> Hambanthota: Rs 0.143 per litre = 14.3 cents = 143/10
        send(post("/api/v1/rates/transport"), maker, """
                {"rateCode":"BGT30","variant":"Sankapala-Hambanthota","payStructure":"WEIGHT_VOLUME",
                 "material":"WET","unit":"LITER","rateCentsNum":1430,"rateCentsDen":100,"effectiveFrom":"%s"}"""
                .formatted(effective))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.rateCentsNum").value(143))
                .andExpect(jsonPath("$.rateCentsDen").value(10));

        send(post("/api/v1/rates/transport"), maker, """
                {"rateCode":"BGT01","payStructure":"WEIGHT_VOLUME","unit":"TRIP","rateCentsNum":142,"rateCentsDen":1,
                 "effectiveFrom":"%s"}""".formatted(effective))
                .andExpect(status().isBadRequest());
        send(post("/api/v1/rates/transport"), maker, """
                {"rateCode":"BGT01","payStructure":"WEIGHT_VOLUME","unit":"KG","kmMin":300,"kmMax":99,
                 "rateCentsNum":142,"rateCentsDen":1,"effectiveFrom":"%s"}""".formatted(effective))
                .andExpect(status().isBadRequest());
        send(post("/api/v1/rates/transport"), maker, """
                {"rateCode":"BGT14","payStructure":"MONTHLY_FIXED","unit":"MONTH","rateCentsNum":4500000,
                 "rateCentsDen":1,"effectiveFrom":"%s"}""".formatted(effective))
                .andExpect(status().isBadRequest());
    }

    @Test
    void extraWorkSupportsPoolsPieceRatesAndHourly() throws Exception {
        send(post("/api/v1/rates/extra-work"), maker, """
                {"taskCode":"BGA01","payType":"TEAM_POOL","poolCents":600000,"effectiveFrom":"%s"}"""
                .formatted(effective)).andExpect(status().isCreated());
        // BGA20 bag checking Rs 0.013 per bag = 1.3 cents = 13/10
        send(post("/api/v1/rates/extra-work"), maker, """
                {"taskCode":"BGA20","payType":"PIECE_RATE","pieceUnit":"BAG","rateCentsNum":13,"rateCentsDen":10,
                 "effectiveFrom":"%s"}""".formatted(effective))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.rateCentsNum").value(13));
        send(post("/api/v1/rates/extra-work"), maker, """
                {"taskCode":"BGA19","payType":"HOURLY","rateCentsNum":23500,"rateCentsDen":1,"effectiveFrom":"%s"}"""
                .formatted(effective)).andExpect(status().isCreated());
        send(post("/api/v1/rates/extra-work"), maker, """
                {"taskCode":"BGA09","variant":"Main Office","payType":"TEAM_POOL","poolCents":30000,"effectiveFrom":"%s"}"""
                .formatted(effective)).andExpect(status().isCreated());

        // malformed shapes
        send(post("/api/v1/rates/extra-work"), maker, """
                {"taskCode":"BGA01","payType":"TEAM_POOL","rateCentsNum":5,"rateCentsDen":1,"effectiveFrom":"%s"}"""
                .formatted(effective)).andExpect(status().isBadRequest());
        send(post("/api/v1/rates/extra-work"), maker, """
                {"taskCode":"BGA20","payType":"PIECE_RATE","rateCentsNum":13,"rateCentsDen":10,"effectiveFrom":"%s"}"""
                .formatted(effective)).andExpect(status().isBadRequest());
    }
}
