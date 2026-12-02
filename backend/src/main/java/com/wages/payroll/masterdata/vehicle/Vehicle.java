package com.wages.payroll.masterdata.vehicle;

import com.wages.payroll.masterdata.Enums.VehicleClass;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "vehicles")
public class Vehicle {

    @Id
    @Column(name = "reg_no")
    private String regNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "vehicle_class", nullable = false)
    private VehicleClass vehicleClass;

    @Column(name = "model_code")
    private String modelCode;

    @Column(name = "dry_kg_cap")
    private Integer dryKgCap;

    @Column(name = "wet_liter_cap")
    private Integer wetLiterCap;

    @Column(nullable = false)
    private boolean active = true;

    protected Vehicle() {
    }

    public Vehicle(String regNo) {
        this.regNo = regNo;
    }

    public String getRegNo() { return regNo; }
    public VehicleClass getVehicleClass() { return vehicleClass; }
    public void setVehicleClass(VehicleClass vehicleClass) { this.vehicleClass = vehicleClass; }
    public String getModelCode() { return modelCode; }
    public void setModelCode(String modelCode) { this.modelCode = modelCode; }
    public Integer getDryKgCap() { return dryKgCap; }
    public void setDryKgCap(Integer dryKgCap) { this.dryKgCap = dryKgCap; }
    public Integer getWetLiterCap() { return wetLiterCap; }
    public void setWetLiterCap(Integer wetLiterCap) { this.wetLiterCap = wetLiterCap; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
