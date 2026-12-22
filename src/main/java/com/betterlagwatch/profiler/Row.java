package com.betterlagwatch.profiler;

public record Row(Spot spot, String kind, String name, String mod, String side, String owner, double micros, long calls) {
    public String tp() {
        return "/lagwatch tp " + spot.dim() + " " + spot.x() + " " + spot.y() + " " + spot.z();
    }

    public double percent(double mspt) {
        return mspt > 0 ? micros / (mspt * 1000.0) * 100.0 : 0.0;
    }
}
