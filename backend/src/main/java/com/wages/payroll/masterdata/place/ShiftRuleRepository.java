package com.wages.payroll.masterdata.place;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ShiftRuleRepository extends JpaRepository<ShiftRule, Long> {

    List<ShiftRule> findByPlaceIdOrderByShiftCodeAscEffectiveFromDesc(Long placeId);
}
