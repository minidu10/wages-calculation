package com.wages.payroll.rates;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.wages.payroll.api.error.ApiException;
import com.wages.payroll.masterdata.Enums.ApprovalStatus;
import com.wages.payroll.masterdata.Enums.CostMode;
import com.wages.payroll.masterdata.place.PlaceRepository;
import com.wages.payroll.money.Money;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/api/v1/rates/job")
public class JobRateController
        extends RateControllerSupport<JobRate, JobRateController.JobRateRequest, JobRateController.JobRateResponse> {

    public record JobRateRequest(
            @NotBlank @Pattern(regexp = "^[A-Z0-9_-]{2,30}$") String jobCode,
            @NotNull Long placeId,
            @NotBlank @Pattern(regexp = "^[A-Z_]{2,30}$") String sectionTimerGroup,
            @Size(max = 300) String description,
            @NotNull @Min(0) Long basicCents,
            @NotNull @Min(0) Long allowanceCents,
            @NotNull @Min(1) Long fullDailyCents,
            @NotNull CostMode costMode,
            @Min(1) @Max(10) Integer otMultiplierNum,
            @Min(1) @Max(10) Integer otMultiplierDen,
            Boolean epfEligible,
            @NotNull LocalDate effectiveFrom,
            Integer rowVersion) implements RateRequest {
    }

    public record JobRateResponse(Long id, String jobCode, Long placeId, String sectionTimerGroup, String description,
                                  long basicCents, long allowanceCents, long fullDailyCents, CostMode costMode,
                                  int otMultiplierNum, int otMultiplierDen, boolean epfEligible,
                                  LocalDate effectiveFrom, Review review) {
    }

    private final JobRateRepository rates;
    private final PlaceRepository places;

    public JobRateController(RateWorkflow workflow, JobRateRepository rates, PlaceRepository places) {
        super(workflow);
        this.rates = rates;
        this.places = places;
    }

    @Override
    protected JpaRepository<JobRate, Long> repository() {
        return rates;
    }

    @Override
    protected JobRate newEntity() {
        return new JobRate();
    }

    @Override
    protected void apply(JobRate r, JobRateRequest q) {
        if (!places.existsById(q.placeId())) {
            throw ApiException.badRequest("Place " + q.placeId() + " does not exist");
        }
        validateCostMode(q.costMode(), q.basicCents(), q.allowanceCents(), q.fullDailyCents());
        r.setJobCode(q.jobCode());
        r.setPlaceId(q.placeId());
        r.setSectionTimerGroup(q.sectionTimerGroup());
        r.setDescription(q.description() == null || q.description().isBlank() ? null : q.description().strip());
        r.setBasicCents(q.basicCents());
        r.setAllowanceCents(q.allowanceCents());
        r.setFullDailyCents(q.fullDailyCents());
        r.setCostMode(q.costMode());
        r.setOtMultiplierNum(q.otMultiplierNum() == null ? 3 : q.otMultiplierNum());
        r.setOtMultiplierDen(q.otMultiplierDen() == null ? 2 : q.otMultiplierDen());
        r.setEpfEligible(Boolean.TRUE.equals(q.epfEligible()));
        r.setEffectiveFrom(q.effectiveFrom());
    }

    /**
     * ADDITIVE:       full daily = basic + allowance (employer 12% + 3% paid on top)
     * COST_INCLUSIVE: full daily (target cost) = basic + allowance + employer 12% + 3% of basic
     */
    static void validateCostMode(CostMode mode, long basic, long allowance, long fullDaily) {
        long expected = switch (mode) {
            case ADDITIVE -> basic + allowance;
            case COST_INCLUSIVE -> basic + allowance + Money.employerStatutoryCents(basic);
        };
        if (expected != fullDaily) {
            String rule = mode == CostMode.ADDITIVE
                    ? "basic + allowance"
                    : "basic + allowance + employer EPF 12% + ETF 3% of basic (" + Money.employerStatutoryCents(basic) + ")";
            throw ApiException.badRequest("For " + mode + " the full daily rate must equal " + rule + " = "
                    + expected + " cents, but " + fullDaily + " was given");
        }
    }

    @Override
    protected JobRateResponse toResponse(JobRate r) {
        return new JobRateResponse(r.getId(), r.getJobCode(), r.getPlaceId(), r.getSectionTimerGroup(),
                r.getDescription(), r.getBasicCents(), r.getAllowanceCents(), r.getFullDailyCents(), r.getCostMode(),
                r.getOtMultiplierNum(), r.getOtMultiplierDen(), r.isEpfEligible(), r.getEffectiveFrom(), Review.of(r));
    }

    @Override
    protected List<JobRate> search(ApprovalStatus status, String code, Long placeId) {
        Specification<JobRate> spec = Specification.unrestricted();
        if (status != null) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("approvalStatus"), status));
        }
        if (code != null) {
            spec = spec.and((root, q, cb) -> cb.like(root.get("jobCode"), code + "%"));
        }
        if (placeId != null) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("placeId"), placeId));
        }
        return rates.findAll(spec, Sort.by("jobCode").and(Sort.by(Sort.Direction.DESC, "effectiveFrom")));
    }
}
