package com.wages.payroll.masterdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.wages.payroll.support.AbstractIntegrationTest;
import com.wages.payroll.support.Fixtures;

class EmployeeApiIntegrationTest extends AbstractIntegrationTest {

    private final String hr = JWT.token("hr.emp").roles("MAIN_HR").bearer();
    private final String maker = JWT.token("wages.emp").roles("WAGES_MAKER").bearer();

    private long placeA;
    private long placeB;

    @BeforeEach
    void setUp() {
        Fixtures f = new Fixtures(ownerJdbc());
        placeA = f.place("ADDITIVE");
        placeB = f.place("COST_INCLUSIVE");
    }

    private ResultActions send(MockHttpServletRequestBuilder req, String token, String json) throws Exception {
        return mockMvc.perform(req.header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions call(MockHttpServletRequestBuilder req, String token) throws Exception {
        return mockMvc.perform(req.header(HttpHeaders.AUTHORIZATION, token));
    }

    private String createEmployee(long place, String nic, String bank) throws Exception {
        String epf = Fixtures.uniqueCode("E");
        send(post("/api/v1/employees"), hr, """
                {"epfNo":"%s","fullName":"  Test   Worker ","homePlaceId":%d,"payCycle":"WEEKLY",
                 "nic":%s,"bankAccount":%s,"bankCode":"7010","bankBranchCode":"123"}"""
                .formatted(epf, place, nic == null ? "null" : "\"" + nic + "\"", bank == null ? "null" : "\"" + bank + "\""))
                .andExpect(status().isCreated());
        return epf;
    }

    private static String uniqueNic() {
        return String.valueOf(100_000_000_000L + (long) (Math.random() * 899_999_999_999L));
    }

    @Test
    void piiIsEncryptedAtRestAndMaskedInResponses() throws Exception {
        String nic = uniqueNic();
        String epf = createEmployee(placeA, nic, "0012-3456-7890");

        Map<String, Object> row = ownerJdbc().queryForMap(
                "SELECT nic_encrypted, bank_account_encrypted, nic_blind_index, full_name FROM employees WHERE epf_no = ?", epf);
        assertThat(new String((byte[]) row.get("nic_encrypted"), StandardCharsets.ISO_8859_1)).doesNotContain(nic);
        assertThat(new String((byte[]) row.get("bank_account_encrypted"), StandardCharsets.ISO_8859_1))
                .doesNotContain("001234567890");
        assertThat((byte[]) row.get("nic_blind_index")).hasSize(32);
        assertThat(row.get("full_name")).isEqualTo("Test Worker");

        call(get("/api/v1/employees/" + epf), maker)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nicMasked").value("********" + nic.substring(8)))
                .andExpect(jsonPath("$.bankAccountMasked").value("********7890"));

        // nothing readable leaks into the audit trail either
        String auditPayload = ownerJdbc().queryForObject(
                "SELECT payload::text FROM audit_logs WHERE entity_type='employees' AND entity_id=? ORDER BY seq LIMIT 1",
                String.class, epf);
        assertThat(auditPayload).doesNotContain(nic).doesNotContain("001234567890").contains("[redacted:sha256:");
    }

    @Test
    void revealingFullPiiIsHrOnlyAndAudited() throws Exception {
        String nic = "85" + uniqueNic().substring(0, 7) + "V";
        String epf = createEmployee(placeA, nic, "998877665544");

        send(post("/api/v1/employees/" + epf + "/sensitive"), maker, """
                {"reason":"bank file check"}""").andExpect(status().isForbidden());

        send(post("/api/v1/employees/" + epf + "/sensitive"), hr, """
                {"reason":"Verify bank details for salary transfer"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nic").value(nic))
                .andExpect(jsonPath("$.bankAccount").value("998877665544"));

        Map<String, Object> audit = ownerJdbc().queryForMap("""
                SELECT actor, payload->>'reason' AS reason FROM audit_logs
                WHERE action = 'EMPLOYEE_PII_VIEWED' AND entity_id = ?""", epf);
        assertThat(audit).containsEntry("actor", "hr.emp")
                .containsEntry("reason", "Verify bank details for salary transfer");
    }

    @Test
    void duplicateNicIsRejectedWithoutDecryptingAnything() throws Exception {
        String nic = uniqueNic();
        createEmployee(placeA, nic, null);
        send(post("/api/v1/employees"), hr, """
                {"epfNo":"%s","fullName":"Dup","homePlaceId":%d,"payCycle":"DAILY","nic":"%s"}"""
                .formatted(Fixtures.uniqueCode("E"), placeA, nic))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.constraint").value("employees_nic_blind_index_key"));
    }

    @Test
    void invalidNicAndBankAreRejected() throws Exception {
        for (String body : new String[]{
                "\"nic\":\"12345\"", "\"nic\":\"12345678A\"", "\"bankAccount\":\"12ab\""}) {
            send(post("/api/v1/employees"), hr, """
                    {"epfNo":"%s","fullName":"X","homePlaceId":%d,"payCycle":"DAILY",%s}"""
                    .formatted(Fixtures.uniqueCode("E"), placeA, body))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void updateKeepsPiiUnlessExplicitlyChangedOrCleared() throws Exception {
        String nic = uniqueNic();
        String epf = createEmployee(placeA, nic, "123456789");
        String base = """
                {"epfNo":"%s","fullName":"Renamed","homePlaceId":%d,"payCycle":"MONTHLY"%s}""";

        send(put("/api/v1/employees/" + epf), hr, base.formatted(epf, placeB, ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nicMasked").value("********" + nic.substring(8)))
                .andExpect(jsonPath("$.homePlaceId").value(placeB));
        send(put("/api/v1/employees/" + epf), hr, base.formatted(epf, placeB, ",\"nic\":\"\",\"bankAccount\":\"\""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nicMasked").doesNotExist())
                .andExpect(jsonPath("$.bankAccountMasked").doesNotExist());
        send(put("/api/v1/employees/" + epf), hr, base.formatted("OTHER1", placeB, ""))
                .andExpect(status().isBadRequest());
    }

    @Test
    void ciphertextMovedToAnotherEmployeeCannotBeDecrypted() throws Exception {
        String victim = createEmployee(placeA, uniqueNic(), "111122223333");
        String attacker = createEmployee(placeA, null, null);
        // A DB-level attacker copies the victim's encrypted bank account onto another row.
        ownerJdbc().update("""
                UPDATE employees SET bank_account_encrypted = (SELECT bank_account_encrypted FROM employees WHERE epf_no = ?)
                WHERE epf_no = ?""", victim, attacker);

        call(get("/api/v1/employees/" + attacker), maker).andExpect(status().is5xxServerError());
    }

    @Test
    void placeManagersSeeOnlyTheirPlaceAndNoPii() throws Exception {
        String mine = createEmployee(placeA, uniqueNic(), "123456789");
        String other = createEmployee(placeB, uniqueNic(), "123456789");
        String pm = JWT.token("pm.a").roles("PLACE_MANAGER").placeId(placeA).bearer();

        call(get("/api/v1/employees?size=200"), pm)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].epfNo").value(hasItem(mine)))
                .andExpect(jsonPath("$.items[*].epfNo").value(not(hasItem(other))))
                .andExpect(jsonPath("$.items[0].nicMasked").doesNotExist())
                .andExpect(jsonPath("$.items[0].bankCode").doesNotExist());
        call(get("/api/v1/employees?placeId=" + placeB), pm).andExpect(status().isForbidden());
        call(get("/api/v1/employees/" + other), pm).andExpect(status().isNotFound());
        call(get("/api/v1/employees/" + mine), pm).andExpect(status().isOk());
        send(post("/api/v1/employees"), pm, """
                {"epfNo":"X1","fullName":"X","homePlaceId":%d,"payCycle":"DAILY"}""".formatted(placeA))
                .andExpect(status().isForbidden());
    }

    @Test
    void searchMatchesNameOrEpfAndEscapesWildcards() throws Exception {
        String epf = createEmployee(placeA, null, null);
        call(get("/api/v1/employees?q=" + epf.toLowerCase()), hr)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].epfNo").value(hasItem(epf)));
        call(get("/api/v1/employees?q=%25&placeId=" + placeA), hr)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
    }
}
