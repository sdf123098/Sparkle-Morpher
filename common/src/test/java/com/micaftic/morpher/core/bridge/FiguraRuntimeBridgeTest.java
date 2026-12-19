package com.micaftic.morpher.core.bridge;

import dev.spm.core.format.figura.FiguraAvatarRuntime.FiguraFrame;
import dev.spm.core.format.figura.FiguraAvatarRuntime.HostSnapshot;
import dev.spm.core.format.figura.FiguraAvatarRuntime.RenderPartState;
import dev.spm.core.format.figura.FiguraAvatarRuntime.TypedEffect;
import dev.spm.core.format.figura.FiguraPermissions;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class FiguraRuntimeBridgeTest {

    @Test
    void bridgesPermissionsTypedEffectsAndUiState() throws Exception {
        String bbmodel = """
                {
                  "meta": {"format_version": "4.5", "model_format": "free"},
                  "resolution": {"width": 16, "height": 16},
                  "elements": [{"name": "cube", "from": [0,0,0], "to": [4,4,4], "faces": {}, "uuid": "u1"}],
                  "outliner": [{"name": "Head", "origin": [0,0,0], "uuid": "g1", "children": ["u1"]}]
                }
                """;
        String lua = """
                renderer:setShadowRadius(0.45)
                renderer:setRenderHUD(false)
                nameplate.ENTITY:setText("Alice [Bridge]")
                local page = action_wheel:newPage("main")
                local pressedCount = 0
                local wheelClicks = 0
                local act = page:newAction(1):title("Wave"):item("minecraft:diamond"):onLeftClick(function()
                    wheelClicks = wheelClicks + 1
                end)
                local kb = keybinds:newKeybind("WaveKey", "key.keyboard.r"):onPress(function()
                    pressedCount = pressedCount + 1
                end)
                models.model.Head:newText("tag"):setText("Hi")
                models.model.Head:setColor(0.5, 0.25, 1.0)
                function events.tick()
                    sounds:playSound("minecraft:entity.experience_orb.pickup", 1, 2, 3, 0.75, 1.25)
                    particles:newParticle("minecraft:flame", 4, 5, 6)
                    host:setActionbar("clicks=" .. wheelClicks .. ",keys=" .. pressedCount)
                end
                """;
        byte[] archive = zip(
                "avatar.json", "{\"name\":\"bridge_test\"}",
                "model.bbmodel", bbmodel,
                "main.lua", lua
        );

        try (FiguraRuntimeBridge host = FiguraRuntimeBridge.create(archive, "bridge_test.zip", "Alice", true);
             FiguraRuntimeBridge remote = FiguraRuntimeBridge.create(archive, "bridge_test.zip", "Bob", false)) {
            assertNotNull(host);
            assertNotNull(remote);
            assertEquals(FiguraPermissions.Level.MAX, host.permissions().level());
            assertEquals(FiguraPermissions.Level.DEFAULT, remote.permissions().level());
            assertTrue(host.permissions().allowActionWheel());
            assertFalse(remote.permissions().allowActionWheel());

            assertTrue(host.triggerWheelAction(1, false));
            host.pressKey("key.keyboard.r");
            host.releaseKey("key.keyboard.r");

            FiguraFrame frame = host.stepFrameForTest(0.0f, HostSnapshot.idle("Alice"));
            assertNotNull(frame);
            assertEquals(0.45d, host.shadowRadius(), 1e-6);
            assertFalse(host.renderHud());
            assertEquals("Alice [Bridge]", host.nameplates().get("ENTITY").text());
            assertEquals(1, host.actionWheel().actions().size());
            assertEquals("Wave", host.actionWheel().actions().get(0).title());
            assertEquals(1, host.keybinds().size());
            assertEquals("WaveKey", host.keybinds().get(0).name());

            RenderPartState headState = host.renderParts().values().stream()
                    .filter(p -> "Head".equals(p.boneName()))
                    .findFirst()
                    .orElse(null);
            assertNotNull(headState);
            assertFalse(headState.tasks().isEmpty());
            assertEquals("tag", headState.tasks().get(0).id());

            TypedEffect.Sound sound = frame.effects().stream()
                    .map(e -> e.asTyped())
                    .filter(TypedEffect.Sound.class::isInstance)
                    .map(TypedEffect.Sound.class::cast)
                    .findFirst()
                    .orElse(null);
            assertNotNull(sound);
            assertEquals("minecraft:entity.experience_orb.pickup", sound.id());
            assertEquals(0.75f, sound.volume(), 1e-4f);
            assertEquals(1.25f, sound.pitch(), 1e-4f);

            TypedEffect.Actionbar actionbar = frame.effects().stream()
                    .map(e -> e.asTyped())
                    .filter(TypedEffect.Actionbar.class::isInstance)
                    .map(TypedEffect.Actionbar.class::cast)
                    .findFirst()
                    .orElse(null);
            assertNotNull(actionbar);
            assertEquals("clicks=1,keys=1", actionbar.text());
        }
    }

    private static byte[] zip(String... entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            for (int i = 0; i < entries.length; i += 2) {
                zos.putNextEntry(new ZipEntry(entries[i]));
                zos.write(entries[i + 1].getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
        return out.toByteArray();
    }
}
