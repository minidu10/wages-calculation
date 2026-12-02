package com.wages.payroll.api;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.wages.payroll.audit.AuditLogService;
import com.wages.payroll.audit.AuditLogService.AuditChainStatus;

@RestController
@RequestMapping("/api/v1/audit")
public class AuditController {

    private final AuditLogService auditLogService;

    public AuditController(AuditLogService auditLogService) {
        this.auditLogService = auditLogService;
    }

    /** Recomputes the full SHA-256 chain; any edited, re-linked or removed row is reported. */
    @GetMapping("/chain-verification")
    @PreAuthorize("hasAnyRole('SYSTEM_ADMIN', 'FINANCE_APPROVER')")
    public AuditChainStatus verifyChain() {
        return auditLogService.verifyChain();
    }
}
