package com.wages.payroll.masterdata.vehicle;

import java.util.List;
import java.util.Locale;

import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.wages.payroll.api.error.ApiException;
import com.wages.payroll.masterdata.Enums.VehicleClass;
import com.wages.payroll.security.Authz;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

@RestController
@RequestMapping("/api/v1/vehicles")
public class VehicleController {

    public record VehicleRequest(
            @NotBlank @Pattern(regexp = "^[A-Za-z0-9 -]{2,20}$") String regNo,
            @NotNull VehicleClass vehicleClass,
            @Pattern(regexp = "^[A-Z0-9]{1,10}$") String modelCode,
            @Min(1) @Max(1_000_000) Integer dryKgCap,
            @Min(1) @Max(1_000_000) Integer wetLiterCap,
            Boolean active) {
    }

    public record VehicleResponse(String regNo, VehicleClass vehicleClass, String modelCode, Integer dryKgCap,
                                  Integer wetLiterCap, boolean active) {
        static VehicleResponse from(Vehicle v) {
            return new VehicleResponse(v.getRegNo(), v.getVehicleClass(), v.getModelCode(), v.getDryKgCap(),
                    v.getWetLiterCap(), v.isActive());
        }
    }

    private final VehicleRepository vehicles;

    public VehicleController(VehicleRepository vehicles) {
        this.vehicles = vehicles;
    }

    @GetMapping
    @PreAuthorize(Authz.VEHICLE_READERS)
    @Transactional(readOnly = true)
    public List<VehicleResponse> list() {
        return vehicles.findAll(Sort.by("regNo")).stream().map(VehicleResponse::from).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Authz.MASTER_DATA_EDITORS)
    @Transactional
    public VehicleResponse create(@Valid @RequestBody VehicleRequest req) {
        String regNo = normalise(req.regNo());
        if (vehicles.existsById(regNo)) {
            throw ApiException.conflict("Vehicle " + regNo + " already exists");
        }
        Vehicle v = new Vehicle(regNo);
        apply(v, req);
        return VehicleResponse.from(vehicles.saveAndFlush(v));
    }

    @PutMapping("/{regNo}")
    @PreAuthorize(Authz.MASTER_DATA_EDITORS)
    @Transactional
    public VehicleResponse update(@PathVariable String regNo, @Valid @RequestBody VehicleRequest req) {
        Vehicle v = vehicles.findById(normalise(regNo)).orElseThrow(() -> ApiException.notFound("Vehicle", regNo));
        if (!v.getRegNo().equals(normalise(req.regNo()))) {
            throw ApiException.badRequest("Registration number cannot be changed");
        }
        apply(v, req);
        return VehicleResponse.from(vehicles.saveAndFlush(v));
    }

    private static void apply(Vehicle v, VehicleRequest req) {
        v.setVehicleClass(req.vehicleClass());
        v.setModelCode(req.modelCode());
        v.setDryKgCap(req.dryKgCap());
        v.setWetLiterCap(req.wetLiterCap());
        if (req.active() != null) {
            v.setActive(req.active());
        }
    }

    static String normalise(String regNo) {
        return regNo.strip().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
    }
}
