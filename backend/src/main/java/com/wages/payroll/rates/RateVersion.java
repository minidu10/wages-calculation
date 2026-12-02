package com.wages.payroll.rates;

import java.time.Instant;
import java.time.LocalDate;

import com.wages.payroll.masterdata.Enums.ApprovalStatus;

import jakarta.persistence.Column;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Version;

/** Common Maker-Checker columns of job_rates, transport_rates and extra_work_rates. */
@MappedSuperclass
public abstract class RateVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    @Enumerated(EnumType.STRING)
    @Column(name = "approval_status", nullable = false)
    private ApprovalStatus approvalStatus = ApprovalStatus.PENDING;

    @Column(name = "proposed_by", nullable = false, updatable = false)
    private String proposedBy;

    @Column(name = "proposed_at", insertable = false, updatable = false)
    private Instant proposedAt;

    @Column(name = "reviewed_by")
    private String reviewedBy;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "review_note")
    private String reviewNote;

    /** Optimistic lock: approvers must approve the exact version they reviewed. */
    @Version
    @Column(name = "row_version", nullable = false)
    private int rowVersion;

    public Long getId() { return id; }
    public LocalDate getEffectiveFrom() { return effectiveFrom; }
    public void setEffectiveFrom(LocalDate effectiveFrom) { this.effectiveFrom = effectiveFrom; }
    public ApprovalStatus getApprovalStatus() { return approvalStatus; }
    public String getProposedBy() { return proposedBy; }
    public Instant getProposedAt() { return proposedAt; }
    public String getReviewedBy() { return reviewedBy; }
    public Instant getReviewedAt() { return reviewedAt; }
    public String getReviewNote() { return reviewNote; }
    public int getRowVersion() { return rowVersion; }

    void markProposed(String maker) {
        this.proposedBy = maker;
        this.approvalStatus = ApprovalStatus.PENDING;
    }

    void markReviewed(ApprovalStatus decision, String checker, Instant at, String note) {
        this.approvalStatus = decision;
        this.reviewedBy = checker;
        this.reviewedAt = at;
        this.reviewNote = note;
    }

    /** Human-readable identity used in messages, e.g. "LWAGP001 @ place 3". */
    public abstract String label();
}
