package com.wages.payroll.masterdata.employee;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.wages.payroll.masterdata.Enums.PayCycle;
import com.wages.payroll.masterdata.employee.EmployeeService.EmployeeCommand;
import com.wages.payroll.masterdata.employee.EmployeeService.EmployeeView;
import com.wages.payroll.masterdata.employee.EmployeeService.PageView;
import com.wages.payroll.masterdata.employee.EmployeeService.SensitiveView;
import com.wages.payroll.security.Authz;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/api/v1/employees")
public class EmployeeController {

    public record EmployeeRequest(
            @NotBlank @Pattern(regexp = "^[A-Za-z0-9/-]{1,20}$") String epfNo,
            @NotBlank @Size(max = 200) String fullName,
            @NotNull Long homePlaceId,
            @NotNull PayCycle payCycle,
            @Size(max = 100) String designation,
            @Size(max = 20) String nic,
            @Size(max = 30) String bankAccount,
            @Pattern(regexp = "^([0-9]{4})?$") String bankCode,
            @Pattern(regexp = "^([0-9]{3})?$") String bankBranchCode,
            Boolean active) {

        EmployeeCommand toCommand() {
            return new EmployeeCommand(epfNo, fullName, homePlaceId, payCycle, designation, nic, bankAccount,
                    bankCode, bankBranchCode, active);
        }
    }

    public record RevealRequest(@NotBlank @Size(min = 5, max = 300) String reason) {
    }

    private final EmployeeService service;

    public EmployeeController(EmployeeService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(Authz.EMPLOYEE_READERS)
    public PageView<EmployeeView> search(@RequestParam(required = false) String q,
                                         @RequestParam(required = false) Long placeId,
                                         @RequestParam(required = false) Boolean active,
                                         @RequestParam(defaultValue = "0") int page,
                                         @RequestParam(defaultValue = "50") int size) {
        return service.search(q, placeId, active, page, size);
    }

    @GetMapping("/{epfNo}")
    @PreAuthorize(Authz.EMPLOYEE_READERS)
    public EmployeeView get(@PathVariable String epfNo) {
        return service.get(epfNo);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Authz.HR)
    public EmployeeView create(@Valid @RequestBody EmployeeRequest req) {
        return service.create(req.toCommand());
    }

    @PutMapping("/{epfNo}")
    @PreAuthorize(Authz.HR)
    public EmployeeView update(@PathVariable String epfNo, @Valid @RequestBody EmployeeRequest req) {
        return service.update(epfNo, req.toCommand());
    }

    /** POST (not GET) so the reason is in the body, not in URLs and access logs. */
    @PostMapping("/{epfNo}/sensitive")
    @PreAuthorize(Authz.HR)
    public SensitiveView revealSensitive(@PathVariable String epfNo, @Valid @RequestBody RevealRequest req) {
        return service.revealSensitive(epfNo, req.reason().strip());
    }
}
