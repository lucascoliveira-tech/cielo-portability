package dev.challenge.central.beneficiary;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "beneficiaries")
public class Beneficiary {

    @Id
    private String id;

    @Enumerated(EnumType.STRING)
    @Column(name = "simulation_scenario")
    private SimulationScenario scenario;

    protected Beneficiary() {
    }

    public String getId() {
        return id;
    }

    public SimulationScenario getScenario() {
        return scenario;
    }
}
