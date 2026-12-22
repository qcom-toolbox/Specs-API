package com.qcomtoolbox.specsapi;

/** One live reading. */
public final class Sensor {

    public enum Kind {
        TEMPERATURE("\u00B0C"), FAN("RPM"), POWER("W"), VOLTAGE("V"), CURRENT("A"), CLOCK("MHz"), LOAD("%"), OTHER("");

        public final String unit;

        Kind(String unit) {
            this.unit = unit;
        }
    }

    /** What it was read from, e.g. "NVIDIA GeForce RTX 5070 Ti". */
    public final String device;
    /** What it measures, e.g. "Hot spot". */
    public final String name;
    public final Kind kind;
    public final double value;
    public final String unit;

    public Sensor(String device, String name, Kind kind, double value) {
        this(device, name, kind, value, kind.unit);
    }

    public Sensor(String device, String name, Kind kind, double value, String unit) {
        this.device = device;
        this.name = name;
        this.kind = kind;
        this.value = value;
        this.unit = unit;
    }

    /** Identifies the same sensor from one reading to the next. */
    public String key() {
        return device + '|' + kind + '|' + name;
    }

    @Override
    public String toString() {
        return device + " / " + name + ": " + value + " " + unit;
    }
}
