package com.wages.payroll.rates;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface ExtraWorkRateRepository extends JpaRepository<ExtraWorkRate, Long>, JpaSpecificationExecutor<ExtraWorkRate> {
}
