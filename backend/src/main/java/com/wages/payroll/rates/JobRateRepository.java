package com.wages.payroll.rates;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface JobRateRepository extends JpaRepository<JobRate, Long>, JpaSpecificationExecutor<JobRate> {
}
