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
import com.wages.payroll.masterdata.Enums.CrewRole;
import com.wages.payroll.masterdata.Enums.Material;
import com.wages.payroll.masterdata.Enums.TransportPayStructure;
import com.wages.payroll.masterdata.Enums.TransportUnit;
import com.wages.payroll.masterdata.Enums.VehicleClass;
import com.wages.payroll.masterdata.employee.EmployeeRepository;
import com.wages.payroll.masterdata.place.PlaceRepository;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/api/v1/rates/transport")
public class TransportRateController extends RateControllerSupport<TransportRate,
        TransportRateController.TransportRateRequest, TransportRateController.TransportRateResponse> {

    public record TransportRateRequest(
            @NotBlank @Pattern(regexp = "^BGT[0-9]{2,3}$") String rateCode,
            @Size(min = 1, max = 100) String variant,
            @NotNull TransportPayStructure payStructure,
            @Size(max = 300) String description,
            Long placeId,
            @Pattern(regexp = "^[A-Z0-9_-]{1,30}$") String routeCode,
            @Min(0) @Max(100_000) Integer kmMin,
            @Min(0) @Max(100_000) Integer kmMax,
            Material material,
            VehicleClass vehicleClass,
            CrewRole crewRole,
            @NotNull TransportUnit unit,
            @NotNull @Min(0) Long rateCentsNum,
            @NotNull @Min(1) Long rateCentsDen,
            @Pattern(regexp = "^[A-Za-z0-9/-]{1,20}$") String epfNo,
            Boolean epfEligible,
            @NotNull LocalDate effectiveFrom,
            Integer rowVersion) implements RateRequest {
    }

    public record TransportRateResponse(Long id, String rateCode, String variant, TransportPayStructure payStructure,
                                        String description, Long placeId, String routeCode, Integer kmMin,
                                        Integer kmMax, Material material, VehicleClass vehicleClass,
                                        CrewRole crewRole, TransportUnit unit, long rateCentsNum, long rateCentsDen,
                                        String epfNo, boolean epfEligible, LocalDate effectiveFrom, Review review) {
    }

    private final TransportRateRepository rates;
    private final PlaceRepository places;
    private final EmployeeRepository employees;

    public TransportRateController(RateWorkflow workflow, TransportRateRepository rates, PlaceRepository places,
                                   EmployeeRepository employees) {
        super(workflow);
        this.rates = rates;
        this.places = places;
        this.employees = employees;
    }

    @Override
    protected JpaRepository<TransportRate, Long> repository() {
        return rates;
    }

    @Override
    protected TransportRate newEntity() {
        return new TransportRate();
    }

    @Override
    protected void apply(TransportRate r, TransportRateRequest q) {
        if (q.placeId() != null && !places.existsById(q.placeId())) {
            throw ApiException.badRequest("Place " + q.placeId() + " does not exist");
        }
        if (q.epfNo() != null && !employees.existsById(q.epfNo().toUpperCase())) {
            throw ApiException.badRequest("Employee " + q.epfNo() + " does not exist");
        }
        if (q.kmMin() != null && q.kmMax() != null && q.kmMax() < q.kmMin()) {
            throw ApiException.badRequest("kmMax must be >= kmMin");
        }
        if (q.payStructure() == TransportPayStructure.WEIGHT_VOLUME
                && q.unit() != TransportUnit.KG && q.unit() != TransportUnit.LITER) {
            throw ApiException.badRequest("WEIGHT_VOLUME rates must be per KG or per LITER");
        }
        if (q.payStructure() == TransportPayStructure.MONTHLY_FIXED && q.epfNo() == null) {
            throw ApiException.badRequest("MONTHLY_FIXED rates are employee-specific: epfNo is required");
        }
        long[] rate = reduce(q.rateCentsNum(), q.rateCentsDen());
        r.setRateCode(q.rateCode());
        r.setVariant(blankToNull(q.variant()));
        r.setPayStructure(q.payStructure());
        r.setDescription(blankToNull(q.description()));
        r.setPlaceId(q.placeId());
        r.setRouteCode(q.routeCode());
        r.setKmMin(q.kmMin());
        r.setKmMax(q.kmMax());
        r.setMaterial(q.material());
        r.setVehicleClass(q.vehicleClass());
        r.setCrewRole(q.crewRole());
        r.setUnit(q.unit());
        r.setRateCentsNum(rate[0]);
        r.setRateCentsDen(rate[1]);
        r.setEpfNo(q.epfNo() == null ? null : q.epfNo().toUpperCase());
        r.setEpfEligible(Boolean.TRUE.equals(q.epfEligible()));
        r.setEffectiveFrom(q.effectiveFrom());
    }

    @Override
    protected TransportRateResponse toResponse(TransportRate r) {
        return new TransportRateResponse(r.getId(), r.getRateCode(), r.getVariant(), r.getPayStructure(),
                r.getDescription(), r.getPlaceId(), r.getRouteCode(), r.getKmMin(), r.getKmMax(), r.getMaterial(),
                r.getVehicleClass(), r.getCrewRole(), r.getUnit(), r.getRateCentsNum(), r.getRateCentsDen(),
                r.getEpfNo(), r.isEpfEligible(), r.getEffectiveFrom(), Review.of(r));
    }

    @Override
    protected List<TransportRate> search(ApprovalStatus status, String code, Long placeId) {
        Specification<TransportRate> spec = Specification.unrestricted();
        if (status != null) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("approvalStatus"), status));
        }
        if (code != null) {
            spec = spec.and((root, q, cb) -> cb.like(root.get("rateCode"), code + "%"));
        }
        if (placeId != null) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("placeId"), placeId));
        }
        return rates.findAll(spec, Sort.by("rateCode", "variant").and(Sort.by(Sort.Direction.DESC, "effectiveFrom")));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
