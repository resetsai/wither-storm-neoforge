package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import io.github.resetsai.witherstorm.flex.volume.StormColumn;
import io.github.resetsai.witherstorm.flex.volume.StormEdits;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Cell;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Section;
import io.github.resetsai.witherstorm.flex.volume.StormEdits.Source;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/**
 * Sparse wound ledger for the immutable authored body_v1 volume (ADR 003 / Q1=A).
 *
 * <p>The authored baseline defines tissue ownership without allocating per-cell records
 * for the 4,293,537,655 authored solid blocks: authored solid cells are tissue by default,
 * and authored air cells never gain tissue identity. Only verified holes where an
 * authored solid cell became air in the authoritative dimension are stored sparsely per
 * section. Unloaded or unknown cells never create new wounds and never erase already
 * verified wounds. This book never writes blocks and never stores inventories.
 */
public final class BodyWoundBook {
    public static final int FORMAT = 1;
    public static final int MAX_WOUNDS = StormEdits.MAX_EDITS;
    public static final int MAX_SECTIONS = StormEdits.MAX_SECTIONS;
    private static final int LIMIT = 30_000_000;

    /** Classification of one address against the authored baseline and sparse wounds. */
    public enum Status {
        INTACT,
        WOUND,
        NATIVE_AIR,
        UNKNOWN
    }

    /** Result of attempting to record one cell observation. */
    public enum Decision {
        RECORDED,
        ALREADY_RECORDED,
        IGNORED_NATIVE_AIR,
        IGNORED_UNLOADED,
        IGNORED_NOT_AIR,
        IGNORED_NON_AUTHORITY,
        IGNORED_OUT_OF_BOUNDS
    }

    private final StormVolume volume;
    private final Map<Section, int[]> wounds = new HashMap<>();
    private int woundCount;
    private long revision;

    public BodyWoundBook(StormVolume volume) {
        this.volume = Objects.requireNonNull(volume);
    }

    public StormVolume volume() {
        return volume;
    }

    public synchronized int woundCount() {
        return woundCount;
    }

    public synchronized int sectionCount() {
        return wounds.size();
    }

    public synchronized long revision() {
        return revision;
    }

    public static boolean inside(int x, int y, int z) {
        return x >= -LIMIT && x < LIMIT && z >= -LIMIT && z < LIMIT
                && y >= StormColumn.LOW && y < StormColumn.HIGH;
    }

    static int slot(int x, int y, int z) {
        return ((y & 15) << 8) | ((z & 15) << 4) | (x & 15);
    }

    private static int find(int[] slots, int slot) {
        return Arrays.binarySearch(slots, slot);
    }

    /**
     * Queries a single address. When loaded is false, an already verified wound is still
     * returned as WOUND; otherwise the cell is UNKNOWN and never assumed to be air or intact.
     */
    public synchronized Status query(int x, int y, int z, boolean loaded) {
        if (!inside(x, y, z)) return Status.UNKNOWN;
        if (contains(x, y, z)) return Status.WOUND;
        if (!loaded) return Status.UNKNOWN;
        return volume.stateAt(x, y, z) == 0 ? Status.NATIVE_AIR : Status.INTACT;
    }

    /** True only if this authored solid address has a verified wound entry. */
    public synchronized boolean isWound(int x, int y, int z) {
        return inside(x, y, z) && contains(x, y, z);
    }

    /** Immutable snapshot of verified wound slots (0..4095, vanilla YZX order) in a section. */
    public synchronized int[] sectionWounds(Section section) {
        var slots = wounds.get(Objects.requireNonNull(section));
        return slots == null ? new int[0] : slots.clone();
    }

    public synchronized List<Section> woundSections() {
        var list = new ArrayList<>(wounds.keySet());
        list.sort(Comparator.comparingInt(Section::y)
                .thenComparingInt(Section::z)
                .thenComparingInt(Section::x));
        return List.copyOf(list);
    }

    private boolean contains(int x, int y, int z) {
        var slots = wounds.get(Section.at(x, y, z));
        return slots != null && find(slots, slot(x, y, z)) >= 0;
    }

    /**
     * Records a single cell observation from the authoritative body dimension.
     *
     * <p>Only authored solid cells that are verified to be plain air (no block entity) in
     * an already loaded authoritative chunk are registered. Player-placed blocks in
     * authored air never gain tissue identity. Failed digs, canceled events, unloaded
     * regions, and non-authoritative projections are rejected without mutating existing
     * verified wounds.
     */
    public synchronized Decision observe(
            int x, int y, int z,
            boolean loaded, boolean authoritative,
            boolean actualIsAir, boolean hasBlockEntity) {
        if (!authoritative) return Decision.IGNORED_NON_AUTHORITY;
        if (!inside(x, y, z)) return Decision.IGNORED_OUT_OF_BOUNDS;
        if (!loaded) return Decision.IGNORED_UNLOADED;
        if (volume.stateAt(x, y, z) == 0) return Decision.IGNORED_NATIVE_AIR;
        if (!actualIsAir || hasBlockEntity) return Decision.IGNORED_NOT_AIR;
        return addVerified(Section.at(x, y, z), slot(x, y, z))
                ? Decision.RECORDED : Decision.ALREADY_RECORDED;
    }

    /**
     * Authoritative entry backed directly by a StormEdits state snapshot/projection.
     * Unknown or unreconciled cells (state &lt; 0) are treated as unloaded and never
     * assumed to be air or wounds.
     */
    public synchronized Decision observe(
            StormEdits edits, int x, int y, int z, boolean authoritative) {
        Objects.requireNonNull(edits);
        require(volume.sha256().equals(edits.volume().sha256()), "原稿摘要不匹配");
        if (!authoritative) return Decision.IGNORED_NON_AUTHORITY;
        if (!inside(x, y, z)) return Decision.IGNORED_OUT_OF_BOUNDS;
        int state = edits.stateAt(x, y, z);
        if (state < 0) return Decision.IGNORED_UNLOADED;
        return observe(x, y, z, true, true, state == 0, false);
    }

    /**
     * Reconciles one section directly against a StormEdits instance. Cells returning
     * state &lt; 0 (UNKNOWN or unreconciled section) are skipped without clearing existing wounds.
     */
    public synchronized int reconcileVerified(
            StormEdits edits, Section section, boolean authoritative) {
        Objects.requireNonNull(edits);
        Objects.requireNonNull(section);
        require(volume.sha256().equals(edits.volume().sha256()), "原稿摘要不匹配");
        if (!authoritative) return 0;
        var window = edits.window(section.bounds());
        return reconcileSection(section, true, true, (x, y, z, baseState, baseGroup) -> {
            int state = window.stateAt(x, y, z);
            if (state < 0) return Cell.UNKNOWN;
            if (state == 0) return Cell.AIR;
            return new Cell(state, window.groupAt(x, y, z));
        });
    }

    /**
     * Reconciles one already loaded authoritative section atomically. If reading throws or
     * exceeds the sparse ledger budget, existing entries in this section remain untouched.
     *
     * @return number of newly recorded wounds in this section
     */
    public synchronized int reconcileSection(
            Section section, boolean loaded, boolean authoritative, Source source) {
        Objects.requireNonNull(section);
        Objects.requireNonNull(source);
        if (!authoritative || !loaded) return 0;
        var existing = wounds.get(section);
        var added = new ArrayList<Integer>();
        int x0 = section.x() * 16, y0 = section.y() * 16, z0 = section.z() * 16;
        for (int s = 0; s < 4096; s++) {
            int x = x0 + (s & 15), y = y0 + (s >> 8), z = z0 + ((s >> 4) & 15);
            int baseState = volume.stateAt(x, y, z);
            int baseGroup = baseState == 0 ? -1 : volume.groupAt(x, y, z);
            var cell = source.read(x, y, z, baseState, baseGroup);
            if (cell == null || cell.equals(Cell.UNKNOWN)) continue;
            if (baseState == 0) continue;
            if (!cell.equals(Cell.AIR)) continue;
            if (existing != null && find(existing, s) >= 0) continue;
            added.add(s);
        }
        if (added.isEmpty()) return 0;
        if (woundCount + added.size() > MAX_WOUNDS || (existing == null && wounds.size() >= MAX_SECTIONS)) {
            throw new IllegalStateException("Body wound ledger budget exhausted");
        }
        int[] merged = merge(existing, added);
        wounds.put(section, merged);
        woundCount += added.size();
        revision++;
        return added.size();
    }

    private boolean addVerified(Section section, int s) {
        var existing = wounds.get(section);
        if (existing != null) {
            int idx = find(existing, s);
            if (idx >= 0) return false;
            require(woundCount < MAX_WOUNDS, "原体伤口账本超出上限");
            int insert = -idx - 1;
            int[] next = new int[existing.length + 1];
            System.arraycopy(existing, 0, next, 0, insert);
            next[insert] = s;
            System.arraycopy(existing, insert, next, insert + 1, existing.length - insert);
            wounds.put(section, next);
        } else {
            require(woundCount < MAX_WOUNDS && wounds.size() < MAX_SECTIONS, "原体伤口账本超出上限");
            wounds.put(section, new int[]{s});
        }
        woundCount++;
        revision++;
        return true;
    }

    private static int[] merge(int[] existing, List<Integer> added) {
        int baseLen = existing == null ? 0 : existing.length;
        int[] next = new int[baseLen + added.size()];
        int i = 0, j = 0, k = 0;
        while (i < baseLen && j < added.size()) {
            int a = existing[i], b = added.get(j);
            if (a < b) {
                next[k++] = a;
                i++;
            } else {
                next[k++] = b;
                j++;
            }
        }
        while (i < baseLen) next[k++] = existing[i++];
        while (j < added.size()) next[k++] = added.get(j++);
        return next;
    }

    /** Serializes only verified sparse wounds and the volume digest. Never stores blocks or NBT items. */
    public synchronized CompoundTag save() {
        var tag = new CompoundTag();
        tag.putInt("Format", FORMAT);
        tag.putString("Sha256", volume.sha256());
        var list = new ListTag();
        for (var section : woundSections()) {
            var entry = new CompoundTag();
            entry.putInt("X", section.x());
            entry.putInt("Y", section.y());
            entry.putInt("Z", section.z());
            entry.putIntArray("Slots", wounds.get(section).clone());
            list.add(entry);
        }
        tag.put("Sections", list);
        return tag;
    }

    /** Restores verified sparse wounds after verifying format, volume digest, order and baseline solidity. */
    public synchronized void read(CompoundTag tag) {
        Objects.requireNonNull(tag);
        if (tag.isEmpty()) {
            wounds.clear();
            woundCount = 0;
            revision++;
            return;
        }
        require(tag.contains("Format", Tag.TAG_INT) && tag.getInt("Format") == FORMAT,
                "原体伤口账本格式不兼容");
        require(tag.contains("Sha256", Tag.TAG_STRING) && volume.sha256().equals(tag.getString("Sha256")),
                "原体伤口账本与当前原稿摘要不匹配");
        Tag rawSections = tag.get("Sections");
        require(rawSections instanceof ListTag, "原体伤口账本缺少节清单");
        var list = (ListTag) rawSections;
        require(list.isEmpty() || list.getElementType() == Tag.TAG_COMPOUND,
                "原体伤口账本节清单元素类型无效");
        require(list.size() <= MAX_SECTIONS, "原体伤口账本节数超出上限");

        Map<Section, int[]> parsed = new HashMap<>();
        int total = 0;
        for (int i = 0; i < list.size(); i++) {
            Tag rawEntry = list.get(i);
            require(rawEntry instanceof CompoundTag, "原体伤口账本节记录类型无效");
            var entry = (CompoundTag) rawEntry;
            require(entry.contains("X", Tag.TAG_INT) && entry.contains("Y", Tag.TAG_INT)
                    && entry.contains("Z", Tag.TAG_INT) && entry.contains("Slots", Tag.TAG_INT_ARRAY),
                    "原体伤口账本节记录不完整");
            var section = new Section(entry.getInt("X"), entry.getInt("Y"), entry.getInt("Z"));
            require(!parsed.containsKey(section), "原体伤口账本存在重复节");
            int[] slots = entry.getIntArray("Slots");
            require(slots.length > 0, "原体伤口账本存在空节");
            total += slots.length;
            require(total <= MAX_WOUNDS, "原体伤口账本伤口总数超出上限");
            int prev = -1;
            int x0 = section.x() * 16, y0 = section.y() * 16, z0 = section.z() * 16;
            for (int s : slots) {
                require(s >= 0 && s < 4096 && s > prev, "原体伤口账本槽位越界、重复或乱序");
                prev = s;
                int x = x0 + (s & 15), y = y0 + (s >> 8), z = z0 + ((s >> 4) & 15);
                require(volume.stateAt(x, y, z) > 0, "原体伤口账本包含原生空气坐标");
            }
            parsed.put(section, slots.clone());
        }

        wounds.clear();
        wounds.putAll(parsed);
        woundCount = total;
        revision++;
    }
}
