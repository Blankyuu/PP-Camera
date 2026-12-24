package pp.camera;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;

/** Client-thread preferences. An in-flight exposure always retains its own snapshot. */
final class Settings {
    enum Tab { AUTO, CREATIVE, PRO }
    record Choice(Mode mode, Tab tab, boolean grid, int halfStops, boolean syncDng,
                  boolean nativeOffscreen, boolean highAA, int delay) {
        Choice(Mode mode, Tab tab, boolean grid) { this(mode,tab,grid,0,false,false,false,0); }
    }
    private record State(Choice current, Choice professional) {}
    private static final Choice DEFAULT = new Choice(Mode.SINGLE, Tab.AUTO, false);
    private final Deque<State> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    final SelfTimer timer = new SelfTimer();
    private Choice professional;
    private final Set<Mode> favorites = EnumSet.noneOf(Mode.class);
    private final List<Mode> recent = new ArrayList<>();
    private final Path file;
    private Choice choice = DEFAULT;
    boolean instantZoom;
    int zoomStep=5;
    void zoom(boolean instant,int step){
        if(step!=1&&step!=5&&step!=10)throw new IllegalArgumentException();
        instantZoom=instant; zoomStep=step; dirty=true;
    }
    private boolean guided, dirty, readOnly;
    private volatile String warning = "";

    Settings(Path file) {
        this.file = file.toAbsolutePath();
        try {
            if (Files.notExists(this.file)) return;
            if (Files.size(this.file) > 65536) throw new IOException("Invalid preferences size");
            Properties data = new Properties();
            try (var in = Files.newBufferedReader(this.file)) { data.load(in); }
            int version = Integer.parseInt(data.getProperty("version", "0"));
            if (version > 1) {
                warning = "pp_camera.config_newer";
                readOnly = true;
                return;
            }
            if (version < 0) throw new IllegalArgumentException();
            // Import unversioned prototypes with the old F7 index, never persist ordinals.
            String mode = data.getProperty("mode");
            if (version == 0 && mode == null)
                mode = switch (data.getProperty("selected", "")) {
                    case "0" -> "single";
                    case "1" -> "high";
                    case "2" -> "stack4";
                    case "3" -> "stack16";
                    case "4" -> "double";
                    default -> throw new IllegalArgumentException();
                };
            choice = new Choice(Mode.parse(mode), Tab.valueOf(data.getProperty("tab", "AUTO")),
                    flag(data, "grid"));
            guided = flag(data, "guided");
            favorites.addAll(modes(data, "favorites"));
            recent.addAll(modes(data, "recent"));
            instantZoom=Boolean.parseBoolean(data.getProperty("instantZoom","false"));
            zoomStep=switch(data.getProperty("zoomStep","5")){case "1"->1;case "10"->10;default->5;};
            dirty = version == 0;
        } catch (IOException | RuntimeException invalid) {
            choice = DEFAULT;
            guided = false;
            favorites.clear();
            recent.clear();
            readOnly = true; // Keep malformed or inaccessible files for user recovery.
            warning = "pp_camera.config_load";
        }
    }

    private static boolean flag(Properties data, String key) {
        return switch (data.getProperty(key, "false")) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException("Invalid flag " + key);
        };
    }

    private static List<Mode> modes(Properties data, String key) {
        return Arrays.stream(data.getProperty(key, "").split(",")).filter(s -> !s.isBlank())
                .map(Mode::parse).distinct().toList();
    }

    Mode mode() { return choice.mode; }
    Tab tab() { return choice.tab; }
    boolean grid() { return choice.grid; }
    boolean favorite(Mode mode) { return favorites.contains(mode); }
    boolean guided() { return guided; }
    String warning() { return warning; }
    boolean canUndo() { return !undo.isEmpty(); }
    boolean canRedo() { return !redo.isEmpty(); }

    Choice snapshot() {
        return new Choice(mode(),tab(),grid(),choice.halfStops,choice.syncDng,
                choice.nativeOffscreen,choice.highAA,timer.delay());
    }
    private State state() { return new State(snapshot(),professional); }
    private void apply(State state) {
        Choice old=choice;
        choice=state.current;
        professional=state.professional;
        timer.select(choice.delay);
        dirty |= old.mode!=mode() || old.tab!=tab() || old.grid!=grid();
    }
    private void change(Choice next) {
        Choice saved=tab()==Tab.PRO && next.tab!=Tab.PRO ? snapshot() : professional;
        if (snapshot().equals(next)) return;
        if (undo.size() >= 32) undo.removeLast();
        undo.push(state());
        redo.clear();
        apply(new State(next,saved));
    }
    private void restore(Deque<State> from, Deque<State> to) {
        if (from.isEmpty()) return;
        to.push(state());
        apply(from.pop());
    }
    void endSession() {
        undo.clear();
        redo.clear();
        apply(new State(new Choice(Mode.SINGLE,Tab.AUTO,grid()),null));
    }
    void undo() { restore(undo, redo); }
    void redo() { restore(redo, undo); }
    void restoreChoice(Choice saved){change(saved);}
    void reset() { change(DEFAULT); }
    void tab(Tab next) {
        if(next==Tab.AUTO) change(new Choice(Mode.SINGLE,next,grid()));
        else if(next==Tab.PRO && tab()!=next && professional!=null) change(professional);
        else update(mode(),next,grid(),choice.halfStops,choice.syncDng,choice.nativeOffscreen,choice.highAA,timer.delay());
    }
    private void update(Mode m,Tab t,boolean g,int ev,boolean sync,boolean off,boolean aa,int delay) {
        change(new Choice(m,t,g,ev,sync,off,aa,m==Mode.SINGLE && !off?delay:0));
    }
    void select(Mode m) { update(m,tab(),grid(),choice.halfStops,choice.syncDng,choice.nativeOffscreen,choice.highAA,timer.delay()); }
    void toggleGrid() { update(mode(),tab(),!grid(),choice.halfStops,choice.syncDng,choice.nativeOffscreen,choice.highAA,timer.delay()); }
    void exposure(int ev) { update(mode(),tab(),grid(),ev,choice.syncDng,choice.nativeOffscreen,choice.highAA,timer.delay()); }
    void toggleScope() { update(mode(),tab(),grid(),choice.halfStops,!choice.syncDng,choice.nativeOffscreen,choice.highAA,timer.delay()); }
    void offscreen(boolean on) { update(mode(),tab(),grid(),choice.halfStops,choice.syncDng,on,choice.highAA,timer.delay()); }
    void toggleAA() { update(mode(),tab(),grid(),choice.halfStops,choice.syncDng,choice.nativeOffscreen,!choice.highAA,timer.delay()); }
    void cycleDelay() { update(mode(),tab(),grid(),choice.halfStops,choice.syncDng,choice.nativeOffscreen,choice.highAA,timer.nextDelay()); }
    void fallback() { update(Mode.SINGLE,tab(),grid(),choice.halfStops,choice.syncDng,false,choice.highAA,0); }
    Choice current() { return choice.delay==timer.delay()?choice:snapshot(); }
    void finishGuide() { guided = dirty = true; }
    void toggleFavorite(Mode mode) {
        if (!favorites.add(mode)) favorites.remove(mode);
        dirty = true;
    }
    void used(Mode mode) {
        if(!recent.isEmpty() && recent.getFirst()==mode) return;
        recent.remove(mode);
        recent.addFirst(mode);
        dirty = true;
    }

    List<Mode> results(String query) {
        return results(query, null);
    }

    List<Mode> results(String query, java.util.function.Function<String,String> translate) {
        List<Mode> order = switch (tab()) {
            case CREATIVE -> List.of(Mode.DOUBLE, Mode.STACK16, Mode.STACK4, Mode.SINGLE, Mode.HIGH);
            case AUTO -> List.of(Mode.SINGLE, Mode.HIGH, Mode.STACK4, Mode.STACK16, Mode.DOUBLE);
            case PRO -> List.of(Mode.values());
        };
        String term = Mode.normalize(query);
        if (Set.of("收藏", "收藏夹", "favorite", "favorites", "stars").contains(term))
            return order.stream().filter(this::favorite).toList();
        if (Set.of("最近", "最近使用", "recent").contains(term)) return List.copyOf(recent);
        if (term.isEmpty()) return query.isBlank() ? order : List.of();
        var tokens = Arrays.stream(query.split("[^\\p{L}\\p{N}×]+")).map(Mode::normalize)
                .filter(s -> !s.isEmpty()).toList();
        int best = 3;
        var hits = new ArrayList<Mode>();
        for (Mode mode : order) {
            int rank = mode.rank(term, tokens, translate);
            if (rank == 3 || rank > best) continue;
            if (rank < best) hits.clear();
            best = rank;
            hits.add(mode);
        }
        return List.copyOf(hits);
    }

    private static String ids(Collection<Mode> modes) {
        return modes.stream().map(m -> m.id).collect(Collectors.joining(","));
    }

    void save() { save(Runnable::run); }
    void save(java.util.concurrent.Executor target) {
        if (readOnly || (!dirty && !warning.equals("pp_camera.config_save"))) return;
        Properties data = new Properties();
        data.setProperty("version", "1");
        data.setProperty("instantZoom",Boolean.toString(instantZoom));
        data.setProperty("zoomStep",Integer.toString(zoomStep));
        data.setProperty("mode", mode().id);
        data.setProperty("tab", tab().name());
        data.setProperty("grid", Boolean.toString(grid()));
        data.setProperty("guided", Boolean.toString(guided));
        data.setProperty("favorites", ids(favorites));
        data.setProperty("recent", ids(recent));
        target.execute(()->write(data));
        dirty=false;
    }
    private void write(Properties data) {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = Files.createTempFile(file.getParent(), "pp_camera_", ".tmp");
            try {
                try (var out = Files.newBufferedWriter(tmp)) { data.store(out, "PP Camera"); }
                try {
                    Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException ex) {
                    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
                }
                warning = "";
            } finally { Files.deleteIfExists(tmp); }
        } catch (IOException | SecurityException ex) {
            warning = "pp_camera.config_save";
        }
    }
}

