package com.wages.payroll.rates;

import com.wages.payroll.masterdata.Enums.CostMode;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** Factory / sub-center job code rate (LWAGP..., LWBNK..., ...). Money in cents. */
@Entity
@Table(name = "job_rates")
public class JobRate extends RateVersion {

    @Column(name = "job_code", nullable = false)
    private String jobCode;

    @Column(name = "place_id", nullable = false)
    private Long placeId;

    @Column(name = "section_timer_group", nullable = false)
    private String sectionTimerGroup;

    private String description;

    @Column(name = "basic_cents", nullable = false)
    private long basicCents;

    @Column(name = "allowance_cents", nullable = false)
    private long allowanceCents;

    @Column(name = "full_daily_cents", nullable = false)
    private long fullDailyCents;

    @Enumerated(EnumType.STRING)
    @Column(name = "cost_mode", nullable = false)
    private CostMode costMode;

    @Column(name = "ot_multiplier_num", nullable = false)
    private int otMultiplierNum = 3;

    @Column(name = "ot_multiplier_den", nullable = false)
    private int otMultiplierDen = 2;

    @Column(name = "is_epf_eligible", nullable = false)
    private boolean epfEligible;

    @Override
    public String label() {
        return jobCode + " @ place " + placeId + " from " + getEffectiveFrom();
    }

    public String getJobCode() { return jobCode; }
    public void setJobCode(String jobCode) { this.jobCode = jobCode; }
    public Long getPlaceId() { return placeId; }
    public void setPlaceId(Long placeId) { this.placeId = placeId; }
    public String getSectionTimerGroup() { return sectionTimerGroup; }
    public void setSectionTimerGroup(String sectionTimerGroup) { this.sectionTimerGroup = sectionTimerGroup; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public long getBasicCents() { return basicCents; }
    public void setBasicCents(long basicCents) { this.basicCents = basicCents; }
    public long getAllowanceCents() { return allowanceCents; }
    public void setAllowanceCents(long allowanceCents) { this.allowanceCents = allowanceCents; }
    public long getFullDailyCents() { return fullDailyCents; }
    public void setFullDailyCents(long fullDailyCents) { this.fullDailyCents = fullDailyCents; }
    public CostMode getCostMode() { return costMode; }
    public void setCostMode(CostMode costMode) { this.costMode = costMode; }
    public int getOtMultiplierNum() { return otMultiplierNum; }
    public void setOtMultiplierNum(int otMultiplierNum) { this.otMultiplierNum = otMultiplierNum; }
    public int getOtMultiplierDen() { return otMultiplierDen; }
    public void setOtMultiplierDen(int otMultiplierDen) { this.otMultiplierDen = otMultiplierDen; }
    public boolean isEpfEligible() { return epfEligible; }
    public void setEpfEligible(boolean epfEligible) { this.epfEligible = epfEligible; }
}
