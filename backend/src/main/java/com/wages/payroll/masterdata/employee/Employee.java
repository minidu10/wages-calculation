package com.wages.payroll.masterdata.employee;

import java.time.Instant;

import com.wages.payroll.masterdata.Enums.PayCycle;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Employee master ("carder"). NIC / bank account are AES-256-GCM ciphertext (see EmployeeService). */
@Entity
@Table(name = "employees")
public class Employee {

    @Id
    @Column(name = "epf_no")
    private String epfNo;

    @Column(name = "full_name", nullable = false)
    private String fullName;

    @Column(name = "home_place_id", nullable = false)
    private Long homePlaceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "pay_cycle", nullable = false)
    private PayCycle payCycle;

    private String designation;

    @Column(name = "nic_encrypted")
    private byte[] nicEncrypted;

    @Column(name = "nic_blind_index")
    private byte[] nicBlindIndex;

    @Column(name = "bank_account_encrypted")
    private byte[] bankAccountEncrypted;

    @Column(name = "bank_code")
    private String bankCode;

    @Column(name = "bank_branch_code")
    private String bankBranchCode;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "created_at", insertable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private Instant updatedAt;

    protected Employee() {
    }

    public Employee(String epfNo) {
        this.epfNo = epfNo;
    }

    public String getEpfNo() { return epfNo; }
    public String getFullName() { return fullName; }
    public void setFullName(String fullName) { this.fullName = fullName; }
    public Long getHomePlaceId() { return homePlaceId; }
    public void setHomePlaceId(Long homePlaceId) { this.homePlaceId = homePlaceId; }
    public PayCycle getPayCycle() { return payCycle; }
    public void setPayCycle(PayCycle payCycle) { this.payCycle = payCycle; }
    public String getDesignation() { return designation; }
    public void setDesignation(String designation) { this.designation = designation; }
    byte[] getNicEncrypted() { return nicEncrypted; }
    void setNicEncrypted(byte[] nicEncrypted) { this.nicEncrypted = nicEncrypted; }
    void setNicBlindIndex(byte[] nicBlindIndex) { this.nicBlindIndex = nicBlindIndex; }
    byte[] getBankAccountEncrypted() { return bankAccountEncrypted; }
    void setBankAccountEncrypted(byte[] bankAccountEncrypted) { this.bankAccountEncrypted = bankAccountEncrypted; }
    public String getBankCode() { return bankCode; }
    public void setBankCode(String bankCode) { this.bankCode = bankCode; }
    public String getBankBranchCode() { return bankBranchCode; }
    public void setBankBranchCode(String bankBranchCode) { this.bankBranchCode = bankBranchCode; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public Instant getUpdatedAt() { return updatedAt; }
}
