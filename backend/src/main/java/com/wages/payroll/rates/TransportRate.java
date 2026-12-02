package com.wages.payroll.rates;

import com.wages.payroll.masterdata.Enums.CrewRole;
import com.wages.payroll.masterdata.Enums.Material;
import com.wages.payroll.masterdata.Enums.TransportPayStructure;
import com.wages.payroll.masterdata.Enums.TransportUnit;
import com.wages.payroll.masterdata.Enums.VehicleClass;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** Transport (BGT) rate. Rate per unit = rateCentsNum / rateCentsDen cents (e.g. Rs 0.143/L = 143/10). */
@Entity
@Table(name = "transport_rates")
public class TransportRate extends RateVersion {

    @Column(name = "rate_code", nullable = false)
    private String rateCode;

    private String variant;

    @Enumerated(EnumType.STRING)
    @Column(name = "pay_structure", nullable = false)
    private TransportPayStructure payStructure;

    private String description;

    @Column(name = "place_id")
    private Long placeId;

    @Column(name = "route_code")
    private String routeCode;

    @Column(name = "km_min")
    private Integer kmMin;

    @Column(name = "km_max")
    private Integer kmMax;

    @Enumerated(EnumType.STRING)
    private Material material;

    @Enumerated(EnumType.STRING)
    @Column(name = "vehicle_class")
    private VehicleClass vehicleClass;

    @Enumerated(EnumType.STRING)
    @Column(name = "crew_role")
    private CrewRole crewRole;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TransportUnit unit;

    @Column(name = "rate_cents_num", nullable = false)
    private long rateCentsNum;

    @Column(name = "rate_cents_den", nullable = false)
    private long rateCentsDen = 1;

    @Column(name = "epf_no")
    private String epfNo;

    @Column(name = "is_epf_eligible", nullable = false)
    private boolean epfEligible;

    @Override
    public String label() {
        return rateCode + (variant == null ? "" : " (" + variant + ")") + " from " + getEffectiveFrom();
    }

    public String getRateCode() { return rateCode; }
    public void setRateCode(String rateCode) { this.rateCode = rateCode; }
    public String getVariant() { return variant; }
    public void setVariant(String variant) { this.variant = variant; }
    public TransportPayStructure getPayStructure() { return payStructure; }
    public void setPayStructure(TransportPayStructure payStructure) { this.payStructure = payStructure; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Long getPlaceId() { return placeId; }
    public void setPlaceId(Long placeId) { this.placeId = placeId; }
    public String getRouteCode() { return routeCode; }
    public void setRouteCode(String routeCode) { this.routeCode = routeCode; }
    public Integer getKmMin() { return kmMin; }
    public void setKmMin(Integer kmMin) { this.kmMin = kmMin; }
    public Integer getKmMax() { return kmMax; }
    public void setKmMax(Integer kmMax) { this.kmMax = kmMax; }
    public Material getMaterial() { return material; }
    public void setMaterial(Material material) { this.material = material; }
    public VehicleClass getVehicleClass() { return vehicleClass; }
    public void setVehicleClass(VehicleClass vehicleClass) { this.vehicleClass = vehicleClass; }
    public CrewRole getCrewRole() { return crewRole; }
    public void setCrewRole(CrewRole crewRole) { this.crewRole = crewRole; }
    public TransportUnit getUnit() { return unit; }
    public void setUnit(TransportUnit unit) { this.unit = unit; }
    public long getRateCentsNum() { return rateCentsNum; }
    public void setRateCentsNum(long rateCentsNum) { this.rateCentsNum = rateCentsNum; }
    public long getRateCentsDen() { return rateCentsDen; }
    public void setRateCentsDen(long rateCentsDen) { this.rateCentsDen = rateCentsDen; }
    public String getEpfNo() { return epfNo; }
    public void setEpfNo(String epfNo) { this.epfNo = epfNo; }
    public boolean isEpfEligible() { return epfEligible; }
    public void setEpfEligible(boolean epfEligible) { this.epfEligible = epfEligible; }
}
