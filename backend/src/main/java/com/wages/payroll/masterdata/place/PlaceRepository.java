package com.wages.payroll.masterdata.place;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PlaceRepository extends JpaRepository<Place, Long> {

    List<Place> findAllByOrderByCodeAsc();

    List<Place> findByActiveTrueOrderByCodeAsc();

    Optional<Place> findByCode(String code);
}
