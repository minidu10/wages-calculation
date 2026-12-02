package com.wages.payroll.rates;

import com.wages.payroll.masterdata.Enums.ExtraWorkPayType;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/**
 * Extra work (BGA) rate.
 * TEAM_POOL: poolCents split across participants. PIECE_RATE: num/den cents per pieceUnit.
 * HOURLY: num/den cents per hour (paid per second worked, rounded last).
 */
@Entity
@Table(name = "extra_work_rates")
public class ExtraWorkRate extends RateVersion {

    @Column(name = "task_code", nullable = false)
    private String taskCode;

    private String variant;

    @Column(name = "place_id")
    private Long placeId;

    @Enumerated(EnumType.STRING)
    @Column(name = "pay_type", nullable = false)
    private ExtraWorkPayType payType;

    private String description;

    @Column(name = "pool_cents")
    private Long poolCents;

    @Column(name = "piece_unit")
    private String pieceUnit;

    @Column(name = "rate_cents_num")
    private Long rateCentsNum;

    @Column(name = "rate_cents_den")
    private Long rateCentsDen;

    @Column(name = "is_epf_eligible", nullable = false)
    private boolean epfEligible;

    @Override
    public String label() {
        return taskCode + (variant == null ? "" : " (" + variant + ")") + " from " + getEffectiveFrom();
    }

    public String getTaskCode() { return taskCode; }
    public void setTaskCode(String taskCode) { this.taskCode = taskCode; }
    public String getVariant() { return variant; }
    public void setVariant(String variant) { this.variant = variant; }
    public Long getPlaceId() { return placeId; }
    public void setPlaceId(Long placeId) { this.placeId = placeId; }
    public ExtraWorkPayType getPayType() { return payType; }
    public void setPayType(ExtraWorkPayType payType) { this.payType = payType; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Long getPoolCents() { return poolCents; }
    public void setPoolCents(Long poolCents) { this.poolCents = poolCents; }
    public String getPieceUnit() { return pieceUnit; }
    public void setPieceUnit(String pieceUnit) { this.pieceUnit = pieceUnit; }
    public Long getRateCentsNum() { return rateCentsNum; }
    public void setRateCentsNum(Long rateCentsNum) { this.rateCentsNum = rateCentsNum; }
    public Long getRateCentsDen() { return rateCentsDen; }
    public void setRateCentsDen(Long rateCentsDen) { this.rateCentsDen = rateCentsDen; }
    public boolean isEpfEligible() { return epfEligible; }
    public void setEpfEligible(boolean epfEligible) { this.epfEligible = epfEligible; }
}
