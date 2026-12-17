package dev.yachiyoc.rotation;

import net.minecraft.util.PlayerInput;

/** Check all eight keyboard directions, including yaw wrap and simultaneous modifiers. */
public final class ClientSilentRotationTest {
    private static final String[] DIRECTIONS = {"W", "WA", "A", "SA", "S", "SD", "D", "WD"};

    public static void main(String[] args) {
        if (!ClientSilentRotationTest.class.desiredAssertionStatus()) throw new IllegalStateException("Assertions disabled");
        checkDefaultMode();
        for (int i = 0; i < DIRECTIONS.length; i++) {
            PlayerInput keys = keys(DIRECTIONS[i]);
            for (int steps = -16; steps <= 16; steps++) {
                PlayerInput expected = keys(DIRECTIONS[Math.floorMod(i + steps, 8)]);
                for (float error : new float[] {-22.49F, 0, 22.49F}) {
                    float yaw = steps * 45 + error;
                    assert ClientSilentRotation.compensate(keys, yaw).equals(expected) : DIRECTIONS[i] + " at " + yaw;
                }
            }
        }
        assert ClientSilentRotation.compensate(keys("W"), 179 - (-179)).equals(keys("W"));
        assert ClientSilentRotation.compensate(keys("W"), -90).equals(keys("D"));
        assert ClientSilentRotation.alignYaw(0, 93, 4) == 90;
        assert ClientSilentRotation.alignYaw(0, 105, 4) == 101;
        assert ClientSilentRotation.alignYaw(179, -179, 4) == -181;
        assert ClientSilentRotation.alignYaw(-90, 179, 2) == 180;
        for (String idle : new String[]{"", "AD", "WS", "WASD"}) {
            PlayerInput input = keys(idle);
            assert ClientSilentRotation.compensate(input, 135) == input;
        }
        PlayerInput forward = new PlayerInput(true, false, false, false, false, false, false);
        assert ClientSilentRotation.compensate(forward, 90)
                .equals(new PlayerInput(false, false, true, false, false, false, false));
    }

    private static void checkDefaultMode() {
        assert RotationManager.defaultMode() == RotationMode.CLIENT_SILENT;
        assert RotationManager.resolve(RotationChoice.FOLLOW) == RotationMode.CLIENT_SILENT;
        assert RotationManager.resolve(RotationChoice.SILENT_MOVEMENT) == RotationMode.SILENT_MOVEMENT;
        RotationManager.setDefaultMode(RotationMode.LEGACY_SILENT);
        assert RotationManager.resolve(RotationChoice.FOLLOW) == RotationMode.LEGACY_SILENT;
        RotationManager.setDefaultMode(null);
        assert RotationManager.resolve(null) == RotationMode.CLIENT_SILENT;
    }

    private static PlayerInput keys(String keys) {
        return new PlayerInput(keys.contains("W"), keys.contains("S"), keys.contains("A"),
                keys.contains("D"), true, true, true);
    }
}
