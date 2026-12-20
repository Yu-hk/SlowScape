package com.slowscape.entity;
import jakarta.persistence.*;
@Entity @Table(name="generation_budget")
public class GenerationBudgetEntity {
    @Id @Column(length=32) private String id;
    protected GenerationBudgetEntity() {}
    public GenerationBudgetEntity(String id) { this.id=id; }
}
