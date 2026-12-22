package com.betterlagwatch.report;

import com.betterlagwatch.profiler.GridStats;
import com.betterlagwatch.profiler.Row;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.ToDoubleFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A finding in plain words: a readable name, and a cause and a fix of at most ten words each. */
record PlayerAdvice(String name, String why, String fix) {
    private static final int MAX_NAME_WORDS = 3;
    private static final double DOMINANT_SHARE = 0.5;
    private static final String ONE_SOURCE = "One source: ";
    private static final String RESCAN = "Wait a bit, then run a longer scan.";
    private static final Pattern ALL_SLOTS = Pattern.compile("scans all (\\d+ slots?)");
    private static final Pattern SFM_INTERVAL = Pattern.compile("for example EVERY (\\d+) TICKS instead of (\\d+)");
    private static final Pattern TICK_SPEED = Pattern.compile("for example from (\\d+) to (\\d+) ticks");

    private record Advice(String why, String fix) {
    }

    static PlayerAdvice of(Diagnostics.Finding finding) {
        List<Row> rows = finding.rows();
        if (rows.isEmpty()) {
            return serverLoad(finding.title());
        }
        ToDoubleFunction<Row> own = ownCost(finding);
        Advice advice = finding.why().contains(Diagnostics.ONE_TIME)
                ? new Advice("This may be a one-time startup cost.", RESCAN)
                : inspectedLead(finding, own).orElseGet(() -> general(finding, own));
        return new PlayerAdvice(name(finding), advice.why(), advice.fix());
    }

    private static PlayerAdvice serverLoad(String title) {
        String count = title.split(" ", 2)[0];
        return title.contains(Diagnostics.LOADED_CHUNKS)
                ? new PlayerAdvice(count + " loaded chunks", "Much of the world is loaded; exact cost unknown.",
                        "Lower view distance and remove unused chunk loaders.")
                : new PlayerAdvice(count + " mobs, items and other entities", "Many are loaded at once; exact cost unknown.",
                        "Shrink mob farms and collect dropped items.");
    }

    private static boolean modTotal(Diagnostics.Finding finding) {
        return finding.title().startsWith(Diagnostics.MOD_TOTAL);
    }

    private static boolean total(Diagnostics.Finding finding) {
        return modTotal(finding) || finding.title().startsWith(Diagnostics.BLOCK_TOTAL);
    }

    private static String name(Diagnostics.Finding finding) {
        List<Row> rows = finding.rows();
        Row first = rows.getFirst();
        if (modTotal(finding) && (finding.ae2() || mixed(rows))) {
            return "Everything from " + Diagnostics.MOD_NAMES.getOrDefault(first.mod(), readable(first.mod()));
        }
        if (total(finding)) {
            String label = first.mod().equals("sfm") ? "SFM Manager" : readable(first.name());
            return label + (rows.size() > 1 ? String.format(Locale.US, " (%,d together)", rows.size()) : "");
        }
        if (finding.ae2()) {
            if (rows.size() > 1) {
                return String.format(Locale.US, "%,d tiny ME networks", rows.size());
            }
            String target = AeFindings.target(first.side());
            return source(first) + (target.isEmpty() ? "" : " on " + readable(target).toLowerCase(Locale.ROOT));
        }
        if (first.kind().equals("entity")) {
            String costliest = Diagnostics.costliest(rows);
            return (costliest.equals("minecraft:item") ? "Dropped items" : readable(costliest)) + (mixed(rows) ? " and others" : "") + " in one chunk";
        }
        return first.mod().equals("pipez")
                ? rows.size() + (rows.size() == 1 ? " Pipez pipe" : " Pipez pipes") + " in one chunk" : "SFM Manager";
    }

    private static Advice general(Diagnostics.Finding finding, ToDoubleFunction<Row> own) {
        List<Row> rows = finding.rows();
        Row first = rows.getFirst();
        if (total(finding)) {
            return new Advice(totalWhy(finding, own), modTotal(finding) ? modFix(first.mod(), rows, own) : blockFix(first.name()));
        }
        if (finding.ae2()) {
            return rows.size() > 1 ? new Advice("Every tiny network adds its own cost.", "Remove unused growth accelerators first.")
                    : first.grid() == null ? device(first)
                    : AeFindings.dominantService(first.grid()).map(service -> network(service, finding)).orElseThrow();
        }
        if (first.kind().equals("entity")) {
            String costliest = Diagnostics.costliest(rows);
            if (costliest.equals("minecraft:item")) {
                return new Advice("Dropped items are lying around here.", "Pick them up, or collect them automatically.");
            }
            return mixed(rows)
                    ? new Advice("The " + brief(readable(costliest), "first type") + " costs the most here.", "Remove or move that type first.")
                    : new Advice("They are close together and need constant updates.", "Reduce their number or spread them out.");
        }
        return first.mod().equals("pipez")
                ? new Advice("These pipes are working hard to move things.", modFix("pipez", rows, own))
                : new Advice("Its program does a lot of work.", modFix("sfm", rows, own));
    }

    private static Advice network(String service, Diagnostics.Finding finding) {
        GridStats grid = finding.rows().getFirst().grid();
        return switch (service) {
            case "PathingService" -> finding.fix().startsWith(Diagnostics.WARM_RESCAN)
                    ? new Advice("It was starting up or changing during the scan.", RESCAN)
                    : new Advice("The network restarted during the scan.", "Rescan; if it repeats, keep the whole network loaded.");
            case "StorageService" -> grid.storageBuses() == 0
                    ? new Advice("It keeps counting many different stored items.", "Store fewer item types and remove unused level emitters.")
                    : new Advice("It keeps counting items in connected storage.", "Move items from connected storage to ME drives.");
            case "CraftingService" -> new Advice(grid.activeCpus() > 1
                    ? grid.activeCpus() + " crafting jobs are running at once." : "Automatic crafting is working hard.",
                    "Run fewer or smaller crafting jobs at once.");
            case "TickManagerService" -> new Advice("Many devices in this network are busy.", "Remove buses and other devices you do not use.");
            default -> throw new IllegalStateException("No plain advice for " + service);
        };
    }

    private static Advice device(Row row) {
        if (row.name().endsWith("storage_bus")) {
            return new Advice("It keeps checking every slot of that storage.", "Move the items to ME drives.");
        }
        if (row.name().contains("pattern_provider")) {
            return new Advice("It is busy moving ingredients or finished items.", "Spread its patterns over more providers and machines.");
        }
        return new Advice("This one device takes a lot of time.", "Give it less work, or remove it if unused.");
    }

    private static String totalWhy(Diagnostics.Finding finding, ToDoubleFunction<Row> own) {
        List<Row> rows = finding.rows();
        if (rows.size() == 1) {
            Row only = rows.getFirst();
            return !only.mod().equals("ae2") ? "This one takes a lot of time."
                    : "It all comes from one " + (only.grid() == null ? "device." : "ME network.");
        }
        Row top = rows.stream().max(Comparator.comparingDouble(own)).orElseThrow();
        return dominant(top, finding, own) ? "One " + brief(source(top), "of them") + " causes most of it."
                : String.format(Locale.US, "Together, these %,d add up.", rows.size());
    }

    private static String modFix(String mod, List<Row> rows, ToDoubleFunction<Row> own) {
        return switch (mod) {
            case "ae2" -> sum(rows.stream().filter(Diagnostics::isolated).toList(), own) >= sum(rows, own) * DOMINANT_SHARE
                    ? "Connect or remove devices outside your main network." : "Remove buses and other devices you do not use.";
            case "botanypots" -> "Use fewer pots with better soil.";
            case "create" -> "Stop unused machines and shorten belts.";
            case "mekanism" -> "Shorten cables and pipes, and remove unused machines.";
            case "mysticalagriculture", "mysticalagradditions" -> "Use fewer growth accelerators and fewer, better machines.";
            case "pipez" -> "Use fewer pulling sides and add filters.";
            case "sfm" -> "Run programs less often, with fewer labels.";
            default -> "Use fewer, or switch off unused ones.";
        };
    }

    private static String blockFix(String name) {
        return name.equals("minecraft:hopper") ? "Lock unused hoppers with redstone and shorten hopper chains."
                : "Use fewer, or remove unused ones.";
    }

    // Like the technical advice, a group only follows an inspection when that one source causes most of the cost.
    private static Optional<Advice> inspectedLead(Diagnostics.Finding finding, ToDoubleFunction<Row> own) {
        boolean group = finding.rows().size() > 1 || modTotal(finding) && finding.ae2();
        return finding.rows().stream().filter(row -> row.inspection() != null).max(Comparator.comparingDouble(own))
                .filter(row -> dominant(row, finding, own))
                .map(PlayerAdvice::inspection)
                .map(advice -> group ? new Advice(ONE_SOURCE + Character.toLowerCase(advice.why().charAt(0)) + advice.why().substring(1),
                        advice.fix()) : advice);
    }

    // Inspections carry only text, so phrases must match the profiler inspectors; causes stay within eight words to fit ONE_SOURCE.
    private static Advice inspection(Row row) {
        String why = row.inspection().why();
        String fix = row.inspection().fix();
        return switch (row.mod()) {
            case "ae2", "extendedae" -> row.name().contains("pattern_provider") ? provider(why) : bus(row, why);
            case "sfm" -> manager(why, fix);
            case "mekanism" -> transporter(why, fix);
            case "justdirethings" -> clicker(fix);
            default -> row.mod().startsWith("botanypots") ? pot(why, fix) : create(why);
        };
    }

    private static Advice bus(Row row, String why) {
        String target = brief(readable(AeFindings.target(row.side())), "storage");
        if (why.contains("reads the ME storage behind")) {
            return new Advice("It reads another ME network's storage.", "Keep your storage in one network if possible.");
        }
        if (why.contains("could be read from the side")) {
            return new Advice("It found no item storage on that side.", "Unless it handles fluids, check where it points.");
        }
        Matcher slots = ALL_SLOTS.matcher(why);
        if (slots.find()) {
            return new Advice("It keeps checking all " + slots.group(1) + " there.",
                    why.contains("Report Inaccessible Items is off") ? "Set Report Inaccessible Items to Yes on this bus."
                            : "Move items that change often to ME drives.");
        }
        if (why.contains("had nothing to import")) {
            return new Advice("The " + target + " has nothing to pull.", "Remove it, or switch it off with redstone.");
        }
        if (why.contains("for things to import")) {
            return new Advice("It keeps looking for items to pull in.", "Use one faster bus instead of several.");
        }
        if (why.contains("had no room to export into")) {
            return new Advice("The " + target + " is full.", "Empty the " + target + " or switch off the bus.");
        }
        return why.contains("This bus exports into")
                ? new Advice("It keeps filling the " + target + ".", "Switch it off with redstone when enough is stored.") : null;
    }

    private static Advice provider(String why) {
        if (why.contains("With no empty slot left")) {
            return new Advice("Its return slots are full of finished items.", "Rescan; if still stuck, make room in ME storage.");
        }
        if (why.contains("its return buffer held")) {
            return new Advice("Finished items are waiting to enter ME storage.", "Rescan; if still stuck, make room in ME storage.");
        }
        if (why.contains("it still had to push")) {
            return new Advice("Ingredients are waiting to enter a machine.", "Rescan; if still stuck, make room in the machine.");
        }
        return why.contains("nothing left to push or return")
                ? new Advice("It is busy, but nothing is stuck.", "Spread its patterns over more providers and machines.") : null;
    }

    private static Advice manager(String why, String fix) {
        if (why.contains("has no disk now")) {
            return new Advice("It has no disk, so it does nothing.", "Remove the manager if you do not need it.");
        }
        if (why.contains("no working program")) {
            return new Advice("Its disk has no working program.", "Fix its program, or remove the disk.");
        }
        if (fix.contains("Rescan once it has run")) {
            return new Advice("It has only just started running.", "Scan again once it has run a while.");
        }
        Matcher interval = SFM_INTERVAL.matcher(fix);
        if (interval.find()) {
            return new Advice("Its program runs every " + ticks(interval.group(2)) + ".", "Set its program to run every " + interval.group(1) + " ticks.");
        }
        if (fix.contains("redstone pulses less often")) {
            return new Advice("Redstone signals make it run.", "Send it redstone signals less often.");
        }
        if (fix.contains("spread those timers")) {
            return new Advice("Several of its timers run together.", "Give each timer a different offset.");
        }
        return fix.contains("Remove the labels")
                ? new Advice("Some of its labels point to empty spots.", "Remove those labels with the label gun.") : null;
    }

    private static Advice transporter(String why, String fix) {
        if (why.contains("no destination")) {
            return new Advice("Some items have nowhere to go.", "Add an overflow chest, or empty the full one.");
        }
        if (fix.contains("Pull from a small buffer")) {
            return new Advice("It pulls items from a very large storage.", "Pull from a small chest instead.");
        }
        return why.contains("It pulls items on")
                ? new Advice("It keeps trying to pull items.", "Turn off pulling on sides that do not need it.") : null;
    }

    private static Advice clicker(String fix) {
        Matcher speed = TICK_SPEED.matcher(fix);
        if (speed.find()) {
            return new Advice("It works every " + ticks(speed.group(1)) + ".", "Raise its tick speed setting to " + speed.group(2) + " ticks.");
        }
        return fix.contains("redstone pulses less often")
                ? new Advice("Redstone signals make it run.", "Send it redstone signals less often.") : null;
    }

    private static Advice create(String why) {
        if (why.contains("It works on a basin")) {
            return new Advice("It searches for a recipe whenever ingredients change.", "Keep only one recipe's ingredients in the basin.");
        }
        if (why.contains("It cuts the block in front")) {
            return new Advice("It cuts blocks, or whole trees at once.", "Cut smaller trees, or cut less often.");
        }
        if (why.contains("finished items cannot leave")) {
            return new Advice("Finished items cannot leave the saw.", "Empty whatever is behind the saw.");
        }
        return why.contains("searches all cutting")
                ? new Advice("It searches many recipes for every stack.", "Feed it full stacks instead of single items.") : null;
    }

    private static Advice pot(String why, String fix) {
        if (why.contains("only decoration")) {
            return new Advice("This pot is only decoration.", "Remove it if you do not want it.");
        }
        if (why.contains("The pot is idle")) {
            return new Advice("This pot is missing soil or a crop.", "Add what is missing, or remove the pot.");
        }
        if (fix.contains("Put storage directly below")) {
            return new Advice("Nothing below the pot collects its harvest.", "Put a chest directly below the pot.");
        }
        if (fix.contains("below the pot with storage")) {
            return new Advice("The block below cannot store the harvest.", why.contains("one-off cost")
                    ? "Rescan first. If it persists, try a chest below." : "Replace the block below with a chest.");
        }
        if (fix.contains("Empty or enlarge")) {
            return new Advice("The storage below the pot is full.", "Empty the storage below, or make it bigger.");
        }
        if (fix.contains("Free a slot in")) {
            return new Advice("The storage below has no free slot.", "Free a slot in the storage below.");
        }
        if (fix.contains("Check that")) {
            return new Advice("The pot is full, so harvests are lost.", "Check that the block below accepts these items.");
        }
        if (why.contains("one-off cost")) {
            return new Advice("This may be a one-time startup cost.", "Rescan first. If it repeats, try fewer pots.");
        }
        return why.contains("This chunk holds")
                ? new Advice("Many pots are packed into this chunk.", "Use fewer pots with better soil.") : null;
    }

    // Only parent kinds hold nested time, so what the other rows leave of a total is the parents' own time, as in Diagnostics.
    private static ToDoubleFunction<Row> ownCost(Diagnostics.Finding finding) {
        if (!total(finding)) {
            return Row::micros;
        }
        double parents = Breakdown.inclusiveMicros(finding.rows().stream().filter(PlayerAdvice::parent).toList());
        double nested = Breakdown.inclusiveMicros(finding.rows()) - parents;
        double fraction = parents > 0 ? Math.max(0.0, finding.impactUs() - nested) / parents : 0.0;
        return row -> parent(row) ? row.micros() * fraction : row.micros();
    }

    private static boolean parent(Row row) {
        return Breakdown.PARENT_KINDS.containsValue(row.kind());
    }

    private static boolean dominant(Row row, Diagnostics.Finding finding, ToDoubleFunction<Row> own) {
        return finding.rows().size() == 1 || own.applyAsDouble(row) >= finding.impactUs() * DOMINANT_SHARE;
    }

    private static double sum(List<Row> rows, ToDoubleFunction<Row> own) {
        return rows.stream().mapToDouble(own).sum();
    }

    private static boolean mixed(List<Row> rows) {
        return rows.stream().anyMatch(row -> !row.name().equals(rows.getFirst().name()));
    }

    private static String ticks(String count) {
        return count.equals("1") ? "tick" : count + " ticks";
    }

    private static String source(Row row) {
        return row.grid() != null || row.kind().equals("ae2_grid") ? "ME network" : readable(row.name());
    }

    private static String brief(String name, String otherwise) {
        return name.isEmpty() || name.split(" ").length > MAX_NAME_WORDS ? otherwise
                : name.startsWith("ME ") ? name : name.toLowerCase(Locale.ROOT);
    }

    /** "minecraft:oak_chest" as "Oak chest". */
    private static String readable(String id) {
        String words = id.substring(id.indexOf(':') + 1).replaceAll("[_/.]+", " ").strip();
        return words.isEmpty() ? "" : Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }
}
