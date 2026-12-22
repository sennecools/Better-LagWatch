package com.betterlagwatch.profiler;

public record Row(Spot spot, String kind, String name, String mod, String side, String owner, double micros, long calls, GridStats grid,
        Inspection inspection) {
    /** What the block at this spot is doing and how to make it cheaper; a row without one has a null inspection. */
    public record Inspection(String why, String fix) {
    }

    public Row(Spot spot, String kind, String name, String mod, String side, String owner, double micros, long calls, GridStats grid) {
        this(spot, kind, name, mod, side, owner, micros, calls, grid, null);
    }

    public Row(Spot spot, String kind, String name, String mod, String side, String owner, double micros, long calls) {
        this(spot, kind, name, mod, side, owner, micros, calls, null, null);
    }

    public String displayName() {
        if (!kind.equals("ae2_grid")) {
            return name;
        }
        return grid == null || grid.nodes() == GridStats.UNKNOWN ? "ME Network" : "ME Network (" + grid.nodes() + " nodes)";
    }

    public String tp() {
        return "/lagwatch tp " + spot.dim() + " " + spot.x() + " " + spot.y() + " " + spot.z();
    }

    Row withGrid(GridStats grid) {
        return new Row(spot, kind, name, mod, side, owner, micros, calls, grid, inspection);
    }

    Row withInspection(Inspection inspection) {
        return new Row(spot, kind, name, mod, side, owner, micros, calls, grid, inspection);
    }

    public double percent(double mspt) {
        return mspt > 0 ? micros / (mspt * 1000.0) * 100.0 : 0.0;
    }
}
