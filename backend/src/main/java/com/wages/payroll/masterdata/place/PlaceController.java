package com.wages.payroll.masterdata.place;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.wages.payroll.api.error.ApiException;
import com.wages.payroll.masterdata.Enums.CostMode;
import com.wages.payroll.security.Authz;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Places (main factory, sub-centers, drying floors). Never deleted: deactivate instead. */
@RestController
@RequestMapping("/api/v1/places")
public class PlaceController {

    public record PlaceRequest(
            @NotBlank @Pattern(regexp = "^[A-Z0-9_]{2,20}$", message = "2-20 chars: A-Z, 0-9, _") String code,
            @NotBlank @Size(max = 200) String name,
            @NotNull CostMode costMode,
            Boolean active) {
    }

    public record PlaceResponse(Long id, String code, String name, CostMode costMode, boolean active) {
        static PlaceResponse from(Place p) {
            return new PlaceResponse(p.getId(), p.getCode(), p.getName(), p.getCostMode(), p.isActive());
        }
    }

    private final PlaceRepository places;

    public PlaceController(PlaceRepository places) {
        this.places = places;
    }

    @GetMapping
    @PreAuthorize(Authz.ANY_USER)
    @Transactional(readOnly = true)
    public List<PlaceResponse> list(@RequestParam(defaultValue = "false") boolean includeInactive) {
        List<Place> result = includeInactive ? places.findAllByOrderByCodeAsc() : places.findByActiveTrueOrderByCodeAsc();
        return result.stream().map(PlaceResponse::from).toList();
    }

    @GetMapping("/{id}")
    @PreAuthorize(Authz.ANY_USER)
    @Transactional(readOnly = true)
    public PlaceResponse get(@PathVariable long id) {
        return PlaceResponse.from(find(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Authz.MASTER_DATA_EDITORS)
    @Transactional
    public PlaceResponse create(@Valid @RequestBody PlaceRequest req) {
        Place place = new Place(req.code(), req.name().strip(), req.costMode());
        if (req.active() != null) {
            place.setActive(req.active());
        }
        return PlaceResponse.from(places.saveAndFlush(place));
    }

    @PutMapping("/{id}")
    @PreAuthorize(Authz.MASTER_DATA_EDITORS)
    @Transactional
    public PlaceResponse update(@PathVariable long id, @Valid @RequestBody PlaceRequest req) {
        Place place = find(id);
        if (!place.getCode().equals(req.code())) {
            throw ApiException.badRequest("Place code cannot be changed (it is referenced by imports and reports)");
        }
        place.setName(req.name().strip());
        place.setCostMode(req.costMode());
        if (req.active() != null) {
            place.setActive(req.active());
        }
        return PlaceResponse.from(places.saveAndFlush(place));
    }

    Place find(long id) {
        return places.findById(id).orElseThrow(() -> ApiException.notFound("Place", id));
    }
}
