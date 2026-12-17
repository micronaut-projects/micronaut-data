package io.micronaut.data.oracle.graph.review;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedProperty;
import io.micronaut.data.annotation.Version;
import io.micronaut.data.graph.annotation.Node;
import io.micronaut.data.graph.annotation.Relationship;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * A node with a version, a boolean, a decimal, a date and large objects.
 */
@Node(value = "gauges", labels = "Gauge")
public class Gauge {

    @Id
    private Long id;
    private String name;
    private boolean active;
    @Version
    private Long version;
    @Nullable
    private BigDecimal reading;
    @Nullable
    private LocalDate installed;
    @Nullable
    @MappedProperty(definition = "CLOB")
    private String notes;
    @io.micronaut.core.annotation.Nullable
    private byte[] data;
    @Relationship("CALIBRATED")
    private List<Calibration> calibrations = new ArrayList<>();

    public Gauge(Long id, String name) {
        this.id = id;
        this.name = name;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    public @Nullable BigDecimal getReading() {
        return reading;
    }

    public void setReading(@Nullable BigDecimal reading) {
        this.reading = reading;
    }

    public @Nullable LocalDate getInstalled() {
        return installed;
    }

    public void setInstalled(@Nullable LocalDate installed) {
        this.installed = installed;
    }

    public @Nullable String getNotes() {
        return notes;
    }

    public void setNotes(@Nullable String notes) {
        this.notes = notes;
    }

    public byte @Nullable [] getData() {
        return data;
    }

    public void setData(byte @Nullable [] data) {
        this.data = data;
    }

    public List<Calibration> getCalibrations() {
        return calibrations;
    }

    public void setCalibrations(List<Calibration> calibrations) {
        this.calibrations = calibrations;
    }
}
