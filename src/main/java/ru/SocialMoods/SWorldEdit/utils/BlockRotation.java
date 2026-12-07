package ru.SocialMoods.SWorldEdit.utils;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockDoor;
import cn.nukkit.block.BlockStairs;
import cn.nukkit.block.BlockTrapdoor;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.Tag;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** Rotate directional state using the running core's legacy metadata mappings. */
final class BlockRotation {
    private static final int MAX_PALETTE_BYTES = 16 * 1024 * 1024;
    private static final int[] STAIRS = {2, 3, 1, 0}; // E, W, S, N
    private static final int[] FACING = {0, 1, 5, 4, 2, 3}; // down, up, N, S, W, E
    private static final int[] RAIL = {1, 0, 5, 4, 2, 3, 7, 8, 9, 6};
    private static final Map<String, String> CLOCKWISE = Map.of(
            "north", "east", "east", "south", "south", "west", "west", "north");
    private static BlockRotation cached;

    private record Legacy(int id, int damage) {}
    private record State(int id, String name, Map<String, Object> properties) {}

    private final Map<Legacy, int[]> rotated;

    private BlockRotation(Map<Legacy, int[]> rotated) {
        this.rotated = rotated;
    }

    static synchronized BlockRotation load() throws IOException {
        if (cached != null) return cached;
        try (var raw = Block.class.getClassLoader().getResourceAsStream("runtime_block_states.dat")) {
            if (raw == null) return cached = new BlockRotation(Map.of());
            try (var input = new GZIPInputStream(raw)) {
                byte[] palette = input.readNBytes(MAX_PALETTE_BYTES + 1);
                if (palette.length > MAX_PALETTE_BYTES) throw new IOException("Core block palette exceeds size limit");
                // Some Nukkit readers assume a single input read fills the requested string bytes.
                return cached = fromPalette(NBTIO.readTag(new ByteArrayInputStream(palette), ByteOrder.BIG_ENDIAN, false));
            }
        }
    }

    private static BlockRotation fromPalette(Tag root) {
        if (!(root instanceof ListTag<?> list)) return new BlockRotation(Map.of());
        Map<Legacy, State> states = new HashMap<>();
        Map<State, Integer> metadata = new HashMap<>();
        for (Tag tag : list.getAll()) {
            if (!(tag instanceof CompoundTag entry) || !entry.contains("id") || !entry.contains("data")) continue;
            int id = entry.getInt("id");
            int damage = entry.getShort("data");
            Map<String, Object> properties = new HashMap<>();
            entry.getCompound("states").getTags().forEach((name, value) -> properties.put(name, value.parseValue()));
            State state = new State(id, entry.getString("name"), properties);
            Legacy key = new Legacy(id, damage);
            if (entry.getBoolean("stateOverload")) states.putIfAbsent(key, state);
            else states.put(key, state);
        }
        states.forEach((legacy, state) -> metadata.merge(state, legacy.damage(),
                (first, second) -> preferredMetadata(state, first, second)));
        Map<Legacy, int[]> rotations = new HashMap<>();
        states.forEach((legacy, state) -> {
            State next = clockwise(state);
            if (state.equals(next)) return;
            int[] turns = new int[3];
            for (int i = 0; i < turns.length; i++) {
                turns[i] = next.equals(state) ? legacy.damage() : metadata.getOrDefault(next, legacy.damage());
                next = clockwise(next);
            }
            rotations.put(legacy, turns);
        });
        return new BlockRotation(rotations);
    }

    int damage(Block block, int turns) {
        int damage = block.getDamage();
        if (turns == 0) return damage;
        // The core also generates corner bits for stairs outside the shipped palette.
        if (block instanceof BlockStairs || block instanceof BlockTrapdoor) {
            int facing = damage & 3;
            for (int i = 0; i < turns; i++) facing = STAIRS[facing];
            return (damage & ~3) | facing;
        }
        // A legacy door stores the hinge in the upper half and the facing in the lower half.
        if (block instanceof BlockDoor) {
            return (damage & 8) == 0 ? (damage & ~3) | ((damage + turns) & 3) : damage;
        }
        int[] choices = rotated.get(new Legacy(block.getId(), damage));
        return choices == null ? damage : choices[turns - 1];
    }

    private static int preferredMetadata(State state, int first, int second) {
        // Several unused metadata values alias north on chests and furnaces.
        // Prefer the actual legacy face index when the palette has that mapping.
        Object direction = state.properties().get("minecraft:cardinal_direction");
        int face = direction instanceof String value ? switch (value) {
            case "north" -> 2;
            case "south" -> 3;
            case "west" -> 4;
            case "east" -> 5;
            default -> -1;
        } : -1;
        if (first == face || second == face) return face;
        return Math.min(first, second);
    }

    private static State clockwise(State state) {
        Map<String, Object> properties = new HashMap<>(state.properties());
        state.properties().forEach((key, property) -> {
            if (property instanceof Integer value) {
                int rotatedValue = switch (key) {
                    case "direction", "coral_direction" -> (value + 1) & 3;
                    case "weirdo_direction" -> lookup(STAIRS, value);
                    case "facing_direction" -> lookup(FACING, value);
                    case "ground_sign_direction" -> (value + 4) & 15;
                    case "rail_direction" -> lookup(RAIL, value);
                    case "vine_direction_bits" -> ((value << 1) | (value >> 3)) & 15;
                    case "multi_face_direction_bits" -> rotateFaces(value);
                    case "coral_fan_direction" -> value ^ 1;
                    default -> value;
                };
                if (value != rotatedValue) properties.put(key, rotatedValue);
            } else if (property instanceof String value) {
                String rotatedValue = switch (key) {
                    case "minecraft:cardinal_direction", "minecraft:facing_direction",
                         "torch_facing_direction" -> CLOCKWISE.getOrDefault(value, value);
                    case "pillar_axis", "portal_axis" -> value.equals("x") ? "z" : value.equals("z") ? "x" : value;
                    case "lever_direction", "orientation" -> rotateOrientation(value);
                    default -> value;
                };
                if (!value.equals(rotatedValue)) properties.put(key, rotatedValue);
            }
        });
        return new State(state.id(), state.name(), properties);
    }

    private static int lookup(int[] values, int index) {
        return index >= 0 && index < values.length ? values[index] : index;
    }

    private static int rotateFaces(int bits) {
        int result = bits & ~0x3c;
        for (int face = 2; face < FACING.length; face++) {
            if ((bits & (1 << face)) != 0) result |= 1 << FACING[face];
        }
        return result;
    }

    private static String rotateOrientation(String value) {
        if (value.endsWith("_east_west")) return value.replace("_east_west", "_north_south");
        if (value.endsWith("_north_south")) return value.replace("_north_south", "_east_west");
        String[] parts = value.split("_");
        for (int i = 0; i < parts.length; i++) parts[i] = CLOCKWISE.getOrDefault(parts[i], parts[i]);
        return String.join("_", parts);
    }
}
