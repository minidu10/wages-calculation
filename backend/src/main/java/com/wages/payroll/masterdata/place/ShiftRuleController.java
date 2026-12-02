package com.wages.payroll.masterdata.place;

import java.time.LocalDate;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.wages.payroll.api.error.ApiException;
import com.wages.payroll.common.PeriodLocks;
import com.wages.payroll.security.Authz;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * Versioned shift rules per place. A version dated inside a LOCKED payroll period is history and
 * cannot be created, changed or deleted — add a new version dated after the lock instead.
 */
@RestController
@RequestMapping("/api/v1/places/{placeId}/shift-rules")
public class ShiftRuleController {

    public record ShiftRuleRequest(
            @NotBlank @Pattern(regexp = "^[A-Z0-9_]{1,30}$") String shiftCode,
            @NotNull @Min(0) @Max(86_399) Integer startSec,
            @NotNull @Min(1) @Max(172_800) Integer endSec,
            @NotNull @Min(0) Integer unpaidBreakSec,
            @NotNull @Min(0) @Max(14_400) Integer autoCutBufferSec,
            @NotNull LocalDate effectiveFrom) {
    }

    public record ShiftRuleResponse(Long id, Long placeId, String shiftCode, int startSec, int endSec,
                                    int unpaidBreakSec, int autoCutBufferSec, LocalDate effectiveFrom,
                                    boolean editable) {
    }

    private final ShiftRuleRepository rules;
    private final PlaceController placeController;
    private final PeriodLocks locks;

    public ShiftRuleController(ShiftRuleRepository rules, PlaceController placeController, PeriodLocks locks) {
        this.rules = rules;
        this.placeController = placeController;
        this.locks = locks;
    }

    @GetMapping
    @PreAuthorize(Authz.PAYROLL_USERS)
    @Transactional(readOnly = true)
    public List<ShiftRuleResponse> list(@PathVariable long placeId) {
        placeController.find(placeId);
        return rules.findByPlaceIdOrderByShiftCodeAscEffectiveFromDesc(placeId).stream().map(this::toResponse).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Authz.MASTER_DATA_EDITORS)
    @Transactional
    public ShiftRuleResponse create(@PathVariable long placeId, @Valid @RequestBody ShiftRuleRequest req) {
        placeController.find(placeId);
        ShiftRule rule = new ShiftRule(placeId);
        apply(rule, req);
        return toResponse(rules.saveAndFlush(rule));
    }

    @PutMapping("/{id}")
    @PreAuthorize(Authz.MASTER_DATA_EDITORS)
    @Transactional
    public ShiftRuleResponse update(@PathVariable long placeId, @PathVariable long id,
                                    @Valid @RequestBody ShiftRuleRequest req) {
        ShiftRule rule = findEditable(placeId, id);
        apply(rule, req);
        return toResponse(rules.saveAndFlush(rule));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(Authz.MASTER_DATA_EDITORS)
    @Transactional
    public void delete(@PathVariable long placeId, @PathVariable long id) {
        rules.delete(findEditable(placeId, id));
    }

    private ShiftRule findEditable(long placeId, long id) {
        ShiftRule rule = rules.findById(id)
                .filter(r -> r.getPlaceId() == placeId)
                .orElseThrow(() -> ApiException.notFound("Shift rule", id));
        if (!locks.isOpen(rule.getEffectiveFrom())) {
            throw ApiException.conflict("This shift rule is inside a locked payroll period (" + locks.describeLock()
                    + "); add a new version instead of editing history");
        }
        return rule;
    }

    private void apply(ShiftRule rule, ShiftRuleRequest req) {
        if (req.endSec() <= req.startSec() || req.endSec() > req.startSec() + 86_400) {
            throw ApiException.badRequest("endSec must be after startSec and within 24 hours (night shifts: add 86400)");
        }
        if (req.unpaidBreakSec() >= req.endSec() - req.startSec()) {
            throw ApiException.badRequest("unpaidBreakSec must be shorter than the shift");
        }
        if (!locks.isOpen(req.effectiveFrom())) {
            throw ApiException.conflict("effectiveFrom must be after the last locked payroll period (" + locks.describeLock() + ")");
        }
        rule.setShiftCode(req.shiftCode());
        rule.setStartSec(req.startSec());
        rule.setEndSec(req.endSec());
        rule.setUnpaidBreakSec(req.unpaidBreakSec());
        rule.setAutoCutBufferSec(req.autoCutBufferSec());
        rule.setEffectiveFrom(req.effectiveFrom());
    }

    private ShiftRuleResponse toResponse(ShiftRule r) {
        return new ShiftRuleResponse(r.getId(), r.getPlaceId(), r.getShiftCode(), r.getStartSec(), r.getEndSec(),
                r.getUnpaidBreakSec(), r.getAutoCutBufferSec(), r.getEffectiveFrom(),
                locks.isOpen(r.getEffectiveFrom()));
    }
}
