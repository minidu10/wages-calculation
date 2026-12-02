package com.wages.payroll.masterdata.place;

import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Clock values are INT seconds from midnight; night shifts are stored normalised (end may exceed 86399). */
@Entity
@Table(name = "shift_rules")
public class ShiftRule {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "place_id", nullable = false, updatable = false)
    private Long placeId;

    @Column(name = "shift_code", nullable = false)
    private String shiftCode;

    @Column(name = "start_sec", nullable = false)
    private int startSec;

    @Column(name = "end_sec", nullable = false)
    private int endSec;

    @Column(name = "unpaid_break_sec", nullable = false)
    private int unpaidBreakSec;

    @Column(name = "auto_cut_buffer_sec", nullable = false)
    private int autoCutBufferSec;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    protected ShiftRule() {
    }

    public ShiftRule(Long placeId) {
        this.placeId = placeId;
    }

    public Long getId() { return id; }
    public Long getPlaceId() { return placeId; }
    public String getShiftCode() { return shiftCode; }
    public void setShiftCode(String shiftCode) { this.shiftCode = shiftCode; }
    public int getStartSec() { return startSec; }
    public void setStartSec(int startSec) { this.startSec = startSec; }
    public int getEndSec() { return endSec; }
    public void setEndSec(int endSec) { this.endSec = endSec; }
    public int getUnpaidBreakSec() { return unpaidBreakSec; }
    public void setUnpaidBreakSec(int unpaidBreakSec) { this.unpaidBreakSec = unpaidBreakSec; }
    public int getAutoCutBufferSec() { return autoCutBufferSec; }
    public void setAutoCutBufferSec(int autoCutBufferSec) { this.autoCutBufferSec = autoCutBufferSec; }
    public LocalDate getEffectiveFrom() { return effectiveFrom; }
    public void setEffectiveFrom(LocalDate effectiveFrom) { this.effectiveFrom = effectiveFrom; }
}
