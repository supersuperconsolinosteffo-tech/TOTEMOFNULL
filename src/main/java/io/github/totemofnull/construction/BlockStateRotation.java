package io.github.totemofnull.construction;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Rotates block-state strings around the vertical axis in quarter turns, clockwise when seen from above.
 *
 * <ul>
 *   <li>{@code facing} north, east, south, west: rotated clockwise. Up and down are unchanged.</li>
 *   <li>{@code axis} x and z: swapped on odd quarter turns. y is unchanged.</li>
 *   <li>{@code rotation} 0-15 (signs, banners, skulls): advanced by four steps per quarter turn.</li>
 *   <li>Side properties north, east, south, west (fences, walls, glass panes, redstone wire): renamed to the
 *       rotated side, values kept.</li>
 * </ul>
 * Other properties (stairs shape, half, hinge, waterlogged and so on) are relative to facing, so they are kept.
 * Rails are rejected when rotated, because their shape values are absolute and have no simple mapping here.
 */
public final class BlockStateRotation {

    private static final String[] SIDES = {"north", "east", "south", "west"};

    private BlockStateRotation() {
    }

    /** @param quarterTurns clockwise quarter turns, 0 to 3 */
    public static String rotate(String state, int quarterTurns) {
        int turns = ((quarterTurns % 4) + 4) % 4;
        int bracket = state.indexOf('[');
        if (turns == 0 || bracket < 0) {
            return state;
        }
        String id = state.substring(0, bracket);
        String body = state.substring(bracket + 1, state.length() - 1);
        Map<String, String> rotated = new LinkedHashMap<>();
        for (String pair : body.split(",")) {
            int eq = pair.indexOf('=');
            String key = pair.substring(0, eq);
            String value = pair.substring(eq + 1);
            if (key.equals("shape") && id.endsWith("rail")) {
                throw new IllegalArgumentException("Rotating rails is not supported: " + state);
            }
            String outKey = key;
            String outValue = value;
            switch (key) {
                case "facing" -> outValue = isSide(value) ? turnSide(value, turns) : value;
                case "axis" -> outValue = turns % 2 == 1 ? swapAxis(value) : value;
                case "rotation" -> outValue = Integer.toString((Integer.parseInt(value) + 4 * turns) % 16);
                default -> {
                    if (isSideName(key)) {
                        outKey = turnSide(key, turns);
                    }
                }
            }
            rotated.put(outKey, outValue);
        }
        StringBuilder sb = new StringBuilder(id).append('[');
        boolean first = true;
        for (Map.Entry<String, String> e : rotated.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            sb.append(e.getKey()).append('=').append(e.getValue());
            first = false;
        }
        return sb.append(']').toString();
    }

    private static boolean isSide(String value) {
        return isSideName(value);
    }

    private static boolean isSideName(String name) {
        for (String side : SIDES) {
            if (side.equals(name)) {
                return true;
            }
        }
        return false;
    }

    private static String turnSide(String side, int turns) {
        for (int i = 0; i < SIDES.length; i++) {
            if (SIDES[i].equals(side)) {
                return SIDES[(i + turns) % 4];
            }
        }
        return side;
    }

    private static String swapAxis(String axis) {
        return switch (axis) {
            case "x" -> "z";
            case "z" -> "x";
            default -> axis;
        };
    }
}
