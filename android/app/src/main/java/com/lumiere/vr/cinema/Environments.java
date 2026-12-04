package com.lumiere.vr.cinema;

import com.lumiere.vr.math.Math3D.Mat4;
import com.lumiere.vr.math.Math3D.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.lumiere.vr.cinema.CinemaScene3D.*;

/**
 * Environments 2, 3, and 4: Forest Campfire, VIP Lounge, Neon Wave.
 */
public final class Environments {
    private Environments() {}

    public static Environment buildForestEnvironment() { return new ForestEnvironment(); }
    public static Environment buildLoungeEnvironment() { return new LoungeEnvironment(); }
    public static Environment buildNeonWaveEnvironment() { return new NeonWaveEnvironment(); }

    private static final class ForestEnvironment extends Environment {
        private static final float SCREEN_W = 11.2f, SCREEN_H = 6.3f, SCREEN_Y = 4.6f, SCREEN_Z = -9.5f, FIRE_Z = -3.4f;
        private final RenderNode flameOuter, flameInner;
        private final PointLight fireLight, screenLightL, screenLightR;

        ForestEnvironment() {
            backgroundColor.set(0.043f, 0.082f, 0.141f);
            fogColor.set(0.043f, 0.082f, 0.141f);
            fogDensity = 0.026f;
            ambientColor.set(0.122f, 0.200f, 0.322f);
            ambientIntensity = 0.55f;
            screenCenter.set(0f, SCREEN_Y, SCREEN_Z);
            screenHalfSize.set(SCREEN_W / 2f, SCREEN_H / 2f);

            Material barkMat = new Material(0x231b16, 0.92f, 0.02f, 1.15f, 0.25f);
            Material foliageMat = new Material(0x102419, 0.85f, 0.02f, 1.25f, 0.35f);
            Material groundMat = new Material(0x131914, 0.94f, 0.02f, 1.1f, 0.2f);
            Material rockMat = new Material(0x2b2d30, 0.85f, 0.08f, 1.0f, 0.45f);

            addNode(createCircle(36f, 48), groundMat).model.rotateX((float) -Math.PI / 2f);
            screenMesh = createCurvedScreen(SCREEN_W, SCREEN_H, 0.1f, 1.65f);
            screenModel.translation(0f, SCREEN_Y, SCREEN_Z);

            Material frameMat = new Material(0x0a0b0e, 0.85f, 0.0f, 0f, 0f);
            Mesh borderGeo = createBox(SCREEN_W + 0.5f, 0.26f, 0.14f);
            addNode(borderGeo, frameMat).model.translation(0f, SCREEN_Y + SCREEN_H / 2f + 0.13f, SCREEN_Z);
            addNode(borderGeo, frameMat).model.translation(0f, SCREEN_Y - SCREEN_H / 2f - 0.13f, SCREEN_Z);

            Mesh poleGeo = createCylinder(0.08f, 0.1f, 10f, 10, false);
            addNode(poleGeo, barkMat).model.translation(-SCREEN_W / 2f - 0.35f, 5f, SCREEN_Z);
            addNode(poleGeo, barkMat).model.translation(SCREEN_W / 2f + 0.35f, 5f, SCREEN_Z);

            int treeCount = 46;
            Mesh trunks = createCylinder(0.18f, 0.32f, 11f, 8, false);
            Mesh cones1 = createCone(2.1f, 4.6f, 8, false);
            Mesh cones2 = createCone(1.6f, 4.0f, 8, false);
            Mesh cones3 = createCone(1.1f, 3.4f, 8, false);
            List<Mat4> tM = new ArrayList<>(), c1M = new ArrayList<>(), c2M = new ArrayList<>(), c3M = new ArrayList<>();
            for (int i = 0; i < treeCount; i++) {
                float angle = (float) ((double) i / treeCount * Math.PI * 2.0);
                float ring = (i % 2 == 0) ? 12.5f : 18.5f;
                float x = (float) (Math.sin(angle) * ring + Math.sin(i * 7.3) * 1.6);
                float z = (float) (Math.cos(angle) * ring - 2.0 + Math.cos(i * 4.1) * 1.6);
                if (z < -4f && z > -11.5f && Math.abs(x) < 7.2f) z -= 6.5f;
                float s = 0.85f + ((i * 17) % 10) * 0.05f, ry = i * 1.1f;
                tM.add(new Mat4().translation(x, 5.2f * s, z).rotateY(ry).scale(s));
                c1M.add(new Mat4().translation(x, 5.4f * s, z).rotateY(ry).scale(s));
                c2M.add(new Mat4().translation(x, 7.7f * s, z).rotateY(ry).scale(s));
                c3M.add(new Mat4().translation(x, 9.8f * s, z).rotateY(ry).scale(s));
            }
            trunks.setInstances(tM); cones1.setInstances(c1M); cones2.setInstances(c2M); cones3.setInstances(c3M);
            addNode(trunks, barkMat); addNode(cones1, foliageMat); addNode(cones2, foliageMat); addNode(cones3, foliageMat);

            Mesh rockGeo = createSphere(0.24f, 6, 4);
            for (int i = 0; i < 10; i++) {
                double a = (double) i / 10.0 * Math.PI * 2.0;
                addNode(rockGeo, rockMat).model.translation((float) Math.cos(a) * 0.82f, 0.12f, FIRE_Z + (float) Math.sin(a) * 0.82f).scale(1.1f, 0.7f, 1.0f);
            }
            Mesh logGeo = createCylinder(0.08f, 0.1f, 1.1f, 8, false);
            for (int i = 0; i < 4; i++) {
                addNode(logGeo, barkMat).model.translation((float) Math.cos(i * 1.57) * 0.18f, 0.18f, FIRE_Z + (float) Math.sin(i * 1.57) * 0.18f)
                    .rotateY(i * 1.4f).rotateZ((float) (Math.PI / 2.0 - 0.35));
            }

            flameOuter = addNode(createCone(0.36f, 0.95f, 10, false), Material.basic(0xff7b29, 0.9f));
            flameInner = addNode(createCone(0.2f, 0.65f, 8, false), Material.basic(0xffd166, 0.95f));
            fireLight = new PointLight(0xff7b29, 4.2f, 16f, 1.5f, 0f, 0.9f, FIRE_Z);
            screenLightL = new PointLight(0x93c5fd, 1.6f, 22f, 1.4f, -3.5f, SCREEN_Y, SCREEN_Z + 1.5f);
            screenLightR = new PointLight(0x93c5fd, 1.6f, 22f, 1.4f, 3.5f, SCREEN_Y, SCREEN_Z + 1.5f);
            lights.add(fireLight); lights.add(screenLightL); lights.add(screenLightR);
        }

        @Override public void setScreenCurve(float curve) {
            if (screenMesh != null) screenMesh.close();
            screenMesh = createCurvedScreen(SCREEN_W, SCREEN_H, curve * 0.4f, 1.65f);
        }
        @Override public void setHouseLights(float level) { ambientIntensity = 0.25f + level * 1.1f; }
        @Override public void updateDynamicLights(float elapsedSec, ReflectionPipeline refl) {
            float flicker = 0.85f + 0.18f * (float) Math.sin(elapsedSec * 11.3) + 0.1f * (float) Math.cos(elapsedSec * 19.7);
            fireLight.intensity = 3.8f * flicker;
            flameOuter.model.translation(0f, 0.55f, FIRE_Z).scale(1f, 0.9f + 0.2f * flicker, 1f);
            flameInner.model.translation(0f, 0.44f, FIRE_Z).scale(1f, 0.85f + 0.25f * flicker, 1f);
            float r = refl.reflectionIntensity;
            screenLightL.setColor(refl.leftColor); screenLightR.setColor(refl.rightColor);
            screenLightL.intensity = 1.4f * r; screenLightR.intensity = 1.4f * r;
        }
    }

    private static final class LoungeEnvironment extends Environment {
        private static final float SCREEN_W = 14.4f, SCREEN_H = 8.1f, SCREEN_Y = 5.1f, SCREEN_Z = -11.4f;
        private final List<PointLight> sconceLights = new ArrayList<>();
        private final PointLight screenLightL, screenLightR;

        LoungeEnvironment() {
            backgroundColor.set(0.024f, 0.027f, 0.047f);
            ambientColor.set(0.157f, 0.176f, 0.239f);
            ambientIntensity = 0.38f;
            screenCenter.set(0f, SCREEN_Y, SCREEN_Z);
            screenHalfSize.set(SCREEN_W / 2f, SCREEN_H / 2f);

            Material bluePanelMat = new Material(0x1c2b42, 0.78f, 0.05f, 1.2f, 0.5f);
            Material darkWoodMat = new Material(0x261a14, 0.35f, 0.15f, 0.9f, 1.25f);
            Material carpetMat = new Material(0x242834, 0.86f, 0.04f, 0.95f, 0.3f);
            Material reclinerMat = new Material(0x1b424d, 0.42f, 0.12f, 1.0f, 1.1f);
            Material trayMat = new Material(0x3b2316, 0.22f, 0.2f, 0.7f, 1.4f);
            Material brassMat = new Material(0xd4a44a, 0.25f, 0.85f, 0.3f, 0.8f);
            Material bulbMat = Material.basic(0xffdf9e, 1.0f);

            float roomW = 18.0f, roomH = 10.6f, roomLen = 23.0f, roomZ = -0.5f;
            screenMesh = createCurvedScreen(SCREEN_W, SCREEN_H, 0.15f, 1.65f);
            screenModel.translation(0f, SCREEN_Y, SCREEN_Z);

            addNode(createPlane(roomLen, roomH), darkWoodMat).model.translation(-roomW / 2f, roomH / 2f, roomZ).rotateY((float) Math.PI / 2f);
            addNode(createPlane(roomLen, roomH), darkWoodMat).model.translation(roomW / 2f, roomH / 2f, roomZ).rotateY((float) -Math.PI / 2f);
            addNode(createPlane(roomW, roomH), darkWoodMat).model.translation(0f, roomH / 2f, SCREEN_Z - 0.35f);
            addNode(createPlane(roomW, roomH), darkWoodMat).model.translation(0f, roomH / 2f, roomZ + roomLen / 2f).rotateY((float) Math.PI);
            addNode(createPlane(roomW, roomLen), darkWoodMat).model.translation(0f, roomH, roomZ).rotateX((float) Math.PI / 2f);
            addNode(createPlane(roomW, roomLen), carpetMat).model.translation(0f, 0f, roomZ).rotateX((float) -Math.PI / 2f);

            Mesh panelGeo = createBox(0.12f, 6.4f, 3.4f), stemGeo = createBox(0.22f, 0.9f, 0.12f), globeGeo = createSphere(0.16f, 12, 12);
            float[] dys = { 0.32f, 0f, -0.32f };
            for (int i = 0; i < 4; i++) {
                float z = -7.5f + i * 4.8f;
                for (int side : new int[] { -1, 1 }) {
                    addNode(panelGeo, bluePanelMat).model.translation(side * (roomW / 2f - 0.08f), 5.0f, z);
                    float sconceZ = z + 2.4f;
                    addNode(stemGeo, brassMat).model.translation(side * (roomW / 2f - 0.15f), 5.6f, sconceZ);
                    for (int gi = 0; gi < 3; gi++) addNode(globeGeo, bulbMat).model.translation(side * (roomW / 2f - 0.34f), 5.6f + dys[gi], sconceZ + (gi - 1) * 0.18f);
                    PointLight pl = new PointLight(0xffcf87, 0.45f, 11f, 1.8f, side * (roomW / 2f - 0.8f), 5.6f, sconceZ);
                    lights.add(pl); sconceLights.add(pl);
                }
            }
            Mesh ribGeo = createBox(roomW - 1f, 0.06f, 0.08f);
            for (float z = -9f; z <= 8.01f; z += 4.2f) addNode(ribGeo, brassMat).model.translation(0f, roomH - 0.04f, z);

            for (float sx : new float[] { -3.8f, 3.8f }) {
                addNode(createBox(4.6f, 0.55f, 1.35f), reclinerMat).model.translation(sx, 0.35f, -7.2f);
                addNode(createBox(4.6f, 0.8f, 0.28f), reclinerMat).model.translation(sx, 0.85f, -6.65f);
            }

            int rows = 4, cols = 6;
            Mesh bases = createBox(1.05f, 0.55f, 1.05f), backs = createBox(1.05f, 1.05f, 0.24f), trays = createBox(0.62f, 0.06f, 0.44f);
            List<Mat4> bM = new ArrayList<>(), kM = new ArrayList<>(), tM = new ArrayList<>();
            for (int r = 0; r < rows; r++) {
                float rowY = r * 0.52f, rowZ = -4.2f + r * 3.1f;
                addNode(createBox(15.2f, rowY + 0.06f, 3.0f), carpetMat).model.translation(0f, (rowY + 0.06f) / 2f, rowZ);
                for (int c = 0; c < cols; c++) {
                    float pairOffset = c < 2 ? -5.0f + c * 1.4f : c < 4 ? -1.0f + (c - 2) * 1.4f : 3.2f + (c - 4) * 1.4f;
                    bM.add(new Mat4().translation(pairOffset, rowY + 0.38f, rowZ));
                    kM.add(new Mat4().translation(pairOffset, rowY + 0.98f, rowZ + 0.42f).rotateX(-0.22f));
                    tM.add(new Mat4().translation(pairOffset + 0.64f, rowY + 0.72f, rowZ - 0.15f));
                }
            }
            bases.setInstances(bM); backs.setInstances(kM); trays.setInstances(tM);
            addNode(bases, reclinerMat); addNode(backs, reclinerMat); addNode(trays, trayMat);

            screenLightL = new PointLight(0x93c5fd, 1.8f, 22f, 1.4f, -4.5f, SCREEN_Y, SCREEN_Z + 1.6f);
            screenLightR = new PointLight(0x93c5fd, 1.8f, 22f, 1.4f, 4.5f, SCREEN_Y, SCREEN_Z + 1.6f);
            lights.add(screenLightL); lights.add(screenLightR);
        }

        @Override public void setScreenCurve(float curve) {
            if (screenMesh != null) screenMesh.close();
            screenMesh = createCurvedScreen(SCREEN_W, SCREEN_H, curve, 1.65f);
        }
        @Override public void setHouseLights(float level) {
            ambientIntensity = 0.12f + level * 0.95f;
            for (PointLight l : sconceLights) l.intensity = 0.15f + level * 1.3f;
        }
        @Override public void updateDynamicLights(float elapsedSec, ReflectionPipeline refl) {
            float r = refl.reflectionIntensity;
            screenLightL.setColor(refl.leftColor); screenLightR.setColor(refl.rightColor);
            screenLightL.intensity = 1.6f * r; screenLightR.intensity = 1.6f * r;
        }
    }

    private static final class NeonWaveEnvironment extends Environment {
        private static final float SCREEN_W = 17.0f, SCREEN_H = 9.56f, SCREEN_Y = 5.3f, SCREEN_Z = -12.0f;
        private final PointLight screenLightL, screenLightR;

        NeonWaveEnvironment() {
            backgroundColor.set(0.012f, 0.020f, 0.047f);
            ambientColor.set(0.086f, 0.141f, 0.278f);
            ambientIntensity = 0.45f;
            screenCenter.set(0f, SCREEN_Y, SCREEN_Z);
            screenHalfSize.set(SCREEN_W / 2f, SCREEN_H / 2f);

            Material deepWallMat = new Material(0x0b1022, 0.65f, 0.12f, 1.25f, 0.8f);
            Material waveFaceMat = new Material(0x101830, 0.45f, 0.2f, 1.1f, 1.2f);
            Material navySeatMat = new Material(0x121d38, 0.42f, 0.18f, 1.0f, 1.1f);
            Material stairAmberMat = new Material(0x422a16, 0.45f, 0.1f, 0.9f, 0.9f);
            Material neonGlowMat = Material.basic(0x2563eb, 1.0f);
            Material downlightMat = Material.basic(0xf8fafc, 1.0f);

            float roomW = 21.5f, roomH = 11.8f, roomLen = 25.0f, roomZ = -0.5f;
            screenMesh = createCurvedScreen(SCREEN_W, SCREEN_H, 0.25f, 1.65f);
            screenModel.translation(0f, SCREEN_Y, SCREEN_Z);

            addNode(createPlane(roomLen, roomH), deepWallMat).model.translation(-roomW / 2f, roomH / 2f, roomZ).rotateY((float) Math.PI / 2f);
            addNode(createPlane(roomLen, roomH), deepWallMat).model.translation(roomW / 2f, roomH / 2f, roomZ).rotateY((float) -Math.PI / 2f);
            addNode(createPlane(roomW, roomH), deepWallMat).model.translation(0f, roomH / 2f, SCREEN_Z - 0.35f);
            addNode(createPlane(roomW, roomH), deepWallMat).model.translation(0f, roomH / 2f, roomZ + roomLen / 2f).rotateY((float) Math.PI);
            addNode(createPlane(roomW, roomLen), deepWallMat).model.translation(0f, roomH, roomZ).rotateX((float) Math.PI / 2f);
            addNode(createPlane(roomW, roomLen), stairAmberMat).model.translation(0f, 0f, roomZ).rotateX((float) -Math.PI / 2f);

            List<Vec3> waveCurve = Arrays.asList(
                new Vec3(0f, -1.6f, -7.5f), new Vec3(0f, 0.6f, -4.5f), new Vec3(0f, 2.2f, -1.0f),
                new Vec3(0f, -0.4f, 2.5f), new Vec3(0f, 1.4f, 6.0f), new Vec3(0f, -1.2f, 8.8f)
            );
            Mesh haloGeo = createTube(waveCurve, 64, 0.14f, 10), waveBodyGeo = createTube(waveCurve, 64, 0.42f, 12);
            for (int side : new int[] { -1, 1 }) {
                addNode(haloGeo, neonGlowMat).model.translation(side * (roomW / 2f - 0.1f), 5.6f, 0.5f);
                addNode(waveBodyGeo, waveFaceMat).model.translation(side * (roomW / 2f - 0.28f), 5.6f, 0.5f);
                lights.add(new PointLight(0x2563eb, 2.4f, 18f, 1.5f, side * (roomW / 2f - 1.5f), 5.8f, -1.0f));
            }

            Mesh spots = createCircle(0.11f, 10);
            List<Mat4> spM = new ArrayList<>();
            for (int r = 0; r < 4; r++) for (int c = 0; c < 10; c++) {
                spM.add(new Mat4().translation((c - 4.5f) * 1.9f, roomH - 0.04f, -10.5f + r * 5.2f).rotateX((float) Math.PI / 2f));
            }
            spots.setInstances(spM); addNode(spots, downlightMat);

            int rowCount = 6, seatsPerRow = 14;
            Mesh backs = createBox(0.64f, 0.88f, 0.16f), cushions = createBox(0.64f, 0.18f, 0.58f);
            List<Mat4> bM = new ArrayList<>(), cM = new ArrayList<>();
            for (int r = 0; r < rowCount; r++) {
                float rowY = r * 0.54f, rowZ = -6.2f + r * 2.45f;
                addNode(createBox(17.2f, rowY + 0.06f, 2.4f), stairAmberMat).model.translation(0f, (rowY + 0.06f) / 2f, rowZ);
                for (int s = 0; s < seatsPerRow; s++) {
                    float sx = (s - (seatsPerRow - 1) / 2.0f) * 1.06f;
                    cM.add(new Mat4().translation(sx, rowY + 0.42f, rowZ));
                    bM.add(new Mat4().translation(sx, rowY + 0.86f, rowZ + 0.25f).rotateX(-0.18f));
                }
            }
            backs.setInstances(bM); cushions.setInstances(cM);
            addNode(backs, navySeatMat); addNode(cushions, navySeatMat);

            screenLightL = new PointLight(0x93c5fd, 2.0f, 26f, 1.35f, -5.0f, SCREEN_Y, SCREEN_Z + 1.8f);
            screenLightR = new PointLight(0x93c5fd, 2.0f, 26f, 1.35f, 5.0f, SCREEN_Y, SCREEN_Z + 1.8f);
            lights.add(screenLightL); lights.add(screenLightR);
        }

        @Override public void setScreenCurve(float curve) {
            if (screenMesh != null) screenMesh.close();
            screenMesh = createCurvedScreen(SCREEN_W, SCREEN_H, curve, 1.65f);
        }
        @Override public void setHouseLights(float level) { ambientIntensity = 0.18f + level * 1.05f; }
        @Override public void updateDynamicLights(float elapsedSec, ReflectionPipeline refl) {
            float r = refl.reflectionIntensity;
            screenLightL.setColor(refl.leftColor); screenLightR.setColor(refl.rightColor);
            screenLightL.intensity = 1.6f * r; screenLightR.intensity = 1.6f * r;
        }
    }
}
