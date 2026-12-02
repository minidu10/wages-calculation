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
import com.wages.payroll.masterdata.Enums.ExtraWorkPayType;
import com.wages.payroll.masterdata.place.PlaceRepository;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/api/v1/rates/extra-work")
public class ExtraWorkRateController extends RateControllerSupport<ExtraWorkRate,
        ExtraWorkRateController.ExtraWorkRateRequest, ExtraWorkRateController.ExtraWorkRateResponse> {

    public record ExtraWorkRateRequest(
            @NotBlank @Pattern(regexp = "^BGA[0-9]{2,3}$") String taskCode,
            @Size(min = 1, max = 100) String variant,
            Long placeId,
            @NotNull ExtraWorkPayType payType,
            @Size(max = 300) String description,
            @Min(1) Long poolCents,
            @Pattern(regexp = "^[A-Z_]{2,30}$") String pieceUnit,
            @Min(0) Long rateCentsNum,
            @Min(1) Long rateCentsDen,
            Boolean epfEligible,
            @NotNull LocalDate effectiveFrom,
            Integer rowVersion) implements RateRequest {
    }

    public record ExtraWorkRateResponse(Long id, String taskCode, String variant, Long placeId,
                                        ExtraWorkPayType payType, String description, Long poolCents,
                                        String pieceUnit, Long rateCentsNum, Long rateCentsDen, boolean epfEligible,
                                        LocalDate effectiveFrom, Review review) {
    }

    private final ExtraWorkRateRepository rates;
    private final PlaceRepository places;

    public ExtraWorkRateController(RateWorkflow workflow, ExtraWorkRateRepository rates, PlaceRepository places) {
        super(workflow);
        this.rates = rates;
        this.places = places;
    }

    @Override
    protected JpaRepository<ExtraWorkRate, Long> repository() {
        return rates;
    }

    @Override
    protected ExtraWorkRate newEntity() {
        return new ExtraWorkRate();
    }

    @Override
    protected void apply(ExtraWorkRate r, ExtraWorkRateRequest q) {
        if (q.placeId() != null && !places.existsById(q.placeId())) {
            throw ApiException.badRequest("Place " + q.placeId() + " does not exist");
        }
        r.setPoolCents(null);
        r.setPieceUnit(null);
        r.setRateCentsNum(null);
        r.setRateCentsDen(null);
        switch (q.payType()) {
            case TEAM_POOL -> {
                if (q.poolCents() == null || q.rateCentsNum() != null || q.pieceUnit() != null) {
                    throw ApiException.badRequest("TEAM_POOL needs poolCents only (no per-unit rate)");
                }
                r.setPoolCents(q.poolCents());
            }
            case PIECE_RATE, HOURLY -> {
                if (q.rateCentsNum() == null || q.rateCentsDen() == null || q.poolCents() != null) {
                    throw ApiException.badRequest(q.payType() + " needs rateCentsNum and rateCentsDen (no pool)");
                }
                if (q.payType() == ExtraWorkPayType.PIECE_RATE && q.pieceUnit() == null) {
                    throw ApiException.badRequest("PIECE_RATE needs pieceUnit (e.g. BAG, PIECE, SIEVER)");
                }
                if (q.payType() == ExtraWorkPayType.HOURLY && q.pieceUnit() != null) {
                    throw ApiException.badRequest("HOURLY rates are per hour; pieceUnit must be empty");
                }
                long[] rate = reduce(q.rateCentsNum(), q.rateCentsDen());
                r.setRateCentsNum(rate[0]);
                r.setRateCentsDen(rate[1]);
                r.setPieceUnit(q.pieceUnit());
            }
        }
        r.setTaskCode(q.taskCode());
        r.setVariant(q.variant() == null || q.variant().isBlank() ? null : q.variant().strip());
        r.setPlaceId(q.placeId());
        r.setPayType(q.payType());
        r.setDescription(q.description() == null || q.description().isBlank() ? null : q.description().strip());
        r.setEpfEligible(Boolean.TRUE.equals(q.epfEligible()));
        r.setEffectiveFrom(q.effectiveFrom());
    }

    @Override
    protected ExtraWorkRateResponse toResponse(ExtraWorkRate r) {
        return new ExtraWorkRateResponse(r.getId(), r.getTaskCode(), r.getVariant(), r.getPlaceId(), r.getPayType(),
                r.getDescription(), r.getPoolCents(), r.getPieceUnit(), r.getRateCentsNum(), r.getRateCentsDen(),
                r.isEpfEligible(), r.getEffectiveFrom(), Review.of(r));
    }

    @Override
    protected List<ExtraWorkRate> search(ApprovalStatus status, String code, Long placeId) {
        Specification<ExtraWorkRate> spec = Specification.unrestricted();
        if (status != null) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("approvalStatus"), status));
        }
        if (code != null) {
            spec = spec.and((root, q, cb) -> cb.like(root.get("taskCode"), code + "%"));
        }
        if (placeId != null) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("placeId"), placeId));
        }
        return rates.findAll(spec, Sort.by("taskCode", "variant").and(Sort.by(Sort.Direction.DESC, "effectiveFrom")));
    }
}
