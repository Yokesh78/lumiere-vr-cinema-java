package com.lumiere.cinema;

import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.lumiere.cinema.CinemaScene3D.*;

/**
 * Environments 2, 3, and 4:
 * - Forest Campfire (twilight pine clearing, suspended screen, animated flickering campfire + exponential fog)
 * - VIP Lounge (slate-blue panels, 3-globe brass sconces, gold ceiling ribs, teal leather recliners + tray tables)
 * - Neon Wave (midnight-blue walls with glowing CatmullRom TubeGeometry wave reliefs, spotlight grid, amber-lit risers)
 */
public final class Environments {

    private Environments() {}

    public static Environment buildForestEnvironment() {
        return new ForestEnvironment();
    }

    public static Environment buildLoungeEnvironment() {
        return new LoungeEnvironment();
    }

    public static Environment buildNeonWaveEnvironment() {
        return new NeonWaveEnvironment();
    }

    // =========================================================================
    // Environment 2: Twilight Pine Forest & Campfire
    // =========================================================================
    private static final class ForestEnvironment extends Environment {
        private static final float SCREEN_W = 11.2f;
        private static final float SCREEN_H = 6.3f;
        private static final float SCREEN_Y = 4.6f;
        private static final float SCREEN_Z = -9.5f;
        private static final float FIRE_Z = -3.4f;

        private final RenderNode flameOuter;
        private final RenderNode flameInner;
        private final PointLight fireLight;
        private final PointLight screenLightL;
        private final PointLight screenLightR;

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

            // Forest ground
            addNode(createCircle(36f, 48), groundMat).model.rotateX((float) -Math.PI / 2f);

            // Suspended outdoor canvas screen
            screenMesh = createCurvedScreen(SCREEN_W, SCREEN_H, 0.1f, 1.65f);
            screenModel.translation(0f, SCREEN_Y, SCREEN_Z);

            Material frameMat = new Material(0x0a0b0e, 0.85f, 0.0f, 0f, 0f);
            Mesh borderGeo = createBox(SCREEN_W + 0.5f, 0.26f, 0.14f);
            ownedMeshes.add(borderGeo);
            addSharedNode(borderGeo, frameMat).model.translation(0f, SCREEN_Y + SCREEN_H / 2f + 0.13f, SCREEN_Z);
            addSharedNode(borderGeo, frameMat).model.translation(0f, SCREEN_Y - SCREEN_H / 2f - 0.13f, SCREEN_Z);

            Mesh poleGeo = createCylinder(0.08f, 0.1f, 10f, 10, false);
            ownedMeshes.add(poleGeo);
            addSharedNode(poleGeo, barkMat).model.translation(-SCREEN_W / 2f - 0.35f, 5f, SCREEN_Z);
            addSharedNode(poleGeo, barkMat).model.translation(SCREEN_W / 2f + 0.35f, 5f, SCREEN_Z);

            // 46 Layered pine trees encircling the clearing
            int treeCount = 46;
            Mesh trunks = createCylinder(0.18f, 0.32f, 11f, 8, false);
            Mesh cones1 = createCone(2.1f, 4.6f, 8, false);
            Mesh cones2 = createCone(1.6f, 4.0f, 8, false);
            Mesh cones3 = createCone(1.1f, 3.4f, 8, false);

            List<Matrix4f> tMats = new ArrayList<>(treeCount);
            List<Matrix4f> c1Mats = new ArrayList<>(treeCount);
            List<Matrix4f> c2Mats = new ArrayList<>(treeCount);
            List<Matrix4f> c3Mats = new ArrayList<>(treeCount);

            for (int i = 0; i < treeCount; i++) {
                float angle = (float) ((double) i / treeCount * Math.PI * 2.0);
                float ring = (i % 2 == 0) ? 12.5f : 18.5f;
                float x = (float) (Math.sin(angle) * ring + Math.sin(i * 7.3) * 1.6);
                float z = (float) (Math.cos(angle) * ring - 2.0 + Math.cos(i * 4.1) * 1.6);
                if (z < -4f && z > -11.5f && Math.abs(x) < 7.2f) z -= 6.5f;
                float s = 0.85f + ((i * 17) % 10) * 0.05f;
                float ry = i * 1.1f;

                tMats.add(new Matrix4f().translation(x, 5.2f * s, z).rotateY(ry).scale(s));
                c1Mats.add(new Matrix4f().translation(x, 5.4f * s, z).rotateY(ry).scale(s));
                c2Mats.add(new Matrix4f().translation(x, 7.7f * s, z).rotateY(ry).scale(s));
                c3Mats.add(new Matrix4f().translation(x, 9.8f * s, z).rotateY(ry).scale(s));
            }
            trunks.setInstances(tMats);
            cones1.setInstances(c1Mats);
            cones2.setInstances(c2Mats);
            cones3.setInstances(c3Mats);
            addNode(trunks, barkMat);
            addNode(cones1, foliageMat);
            addNode(cones2, foliageMat);
            addNode(cones3, foliageMat);

            // Campfire ring (rocks + logs)
            Mesh rockGeo = createSphere(0.24f, 6, 4);
            ownedMeshes.add(rockGeo);
            for (int i = 0; i < 10; i++) {
                double a = (double) i / 10.0 * Math.PI * 2.0;
                addSharedNode(rockGeo, rockMat).model
                    .translation((float) Math.cos(a) * 0.82f, 0.12f, FIRE_Z + (float) Math.sin(a) * 0.82f)
                    .scale(1.1f, 0.7f, 1.0f);
            }
            Mesh logGeo = createCylinder(0.08f, 0.1f, 1.1f, 8, false);
            ownedMeshes.add(logGeo);
            for (int i = 0; i < 4; i++) {
                addSharedNode(logGeo, barkMat).model
                    .translation((float) Math.cos(i * 1.57) * 0.18f, 0.18f, FIRE_Z + (float) Math.sin(i * 1.57) * 0.18f)
                    .rotateY(i * 1.4f)
                    .rotateZ((float) (Math.PI / 2.0 - 0.35));
            }

            // Seating logs around fire
            Mesh benchGeo = createCylinder(0.26f, 0.28f, 2.4f, 10, false);
            ownedMeshes.add(benchGeo);
            float[][] benches = {
                { -2.8f, 0.26f, -2.0f, 0.4f },
                {  2.8f, 0.26f, -2.0f, -0.4f },
                {  0.0f, 0.26f,  1.4f, (float) Math.PI / 2f }
            };
            for (float[] b : benches) {
                addSharedNode(benchGeo, barkMat).model
                    .translation(b[0], b[1], b[2])
                    .rotateY(b[3])
                    .rotateZ((float) Math.PI / 2f);
            }

            // Animated Flame
            flameOuter = addNode(createCone(0.36f, 0.95f, 10, false), Material.basic(0xff7b29, 0.9f));
            flameOuter.model.translation(0f, 0.55f, FIRE_Z);
            flameInner = addNode(createCone(0.2f, 0.65f, 8, false), Material.basic(0xffd166, 0.95f));
            flameInner.model.translation(0f, 0.44f, FIRE_Z);

            fireLight = new PointLight(0xff7b29, 4.2f, 16f, 1.5f, 0f, 0.9f, FIRE_Z);
            screenLightL = new PointLight(0x93c5fd, 1.6f, 22f, 1.4f, -3.5f, SCREEN_Y, SCREEN_Z + 1.5f);
            screenLightR = new PointLight(0x93c5fd, 1.6f, 22f, 1.4f, 3.5f, SCREEN_Y, SCREEN_Z + 1.5f);
            lights.add(fireLight);
            lights.add(screenLightL);
            lights.add(screenLightR);
        }

        @Override
        public void setScreenCurve(float curveAmount) {
            if (screenMesh != null) screenMesh.close();
            screenMesh = createCurvedScreen(SCREEN_W, SCREEN_H, curveAmount * 0.4f, 1.65f);
        }

        @Override
        public void setHouseLights(float level) {
            ambientIntensity = 0.25f + level * 1.1f;
        }

        @Override
        public void updateDynamicLights(float elapsedSec, ReflectionPipeline refl) {
            float flicker = 0.85f + 0.18f * (float) Math.sin(elapsedSec * 11.3) + 0.1f * (float) Math.cos(elapsedSec * 19.7);
            fireLight.intensity = 3.8f * flicker;
            flameOuter.model.identity().translation(0f, 0.55f, FIRE_Z).scale(1f, 0.9f + 0.2f * flicker, 1f);
            flameInner.model.identity().translation(0f, 0.44f, FIRE_Z).scale(1f, 0.85f + 0.25f * flicker, 1f);

            float reflScale = refl.reflectionIntensity;
            screenLightL.setColor(refl.leftColor);
            screenLightR.setColor(refl.rightColor);
            screenLightL.intensity = 1.4f * reflScale;
            screenLightR.intensity = 1.4f * reflScale;
        }
    }

    // =========================================================================
    // Environment 3: VIP Luxury Lounge Cinema
    // =========================================================================
    private static final class LoungeEnvironment extends Environment {
        private static final float SCREEN_W = 14.4f;
        private static final float SCREEN_H = 8.1f;
        private static final float SCREEN_Y = 5.1f;
        private static final float SCREEN_Z = -11.4f;

        private final List<PointLight> sconceLights = new ArrayList<>();
        private final PointLight screenLightL;
        private final PointLight screenLightR;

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

            // Slate-blue panels + 3-globe brass sconces
            Mesh panelGeo = createBox(0.12f, 6.4f, 3.4f);
            Mesh stemGeo = createBox(0.22f, 0.9f, 0.12f);
            Mesh globeGeo = createSphere(0.16f, 12, 12);
            ownedMeshes.add(panelGeo);
            ownedMeshes.add(stemGeo);
            ownedMeshes.add(globeGeo);

            float[] dys = { 0.32f, 0f, -0.32f };
            for (int i = 0; i < 4; i++) {
                float z = -7.5f + i * 4.8f;
                for (int side : new int[] { -1, 1 }) {
                    addSharedNode(panelGeo, bluePanelMat).model.translation(side * (roomW / 2f - 0.08f), 5.0f, z);
                    float sconceZ = z + 2.4f;
                    addSharedNode(stemGeo, brassMat).model.translation(side * (roomW / 2f - 0.15f), 5.6f, sconceZ);
                    for (int gi = 0; gi < 3; gi++) {
                        addSharedNode(globeGeo, bulbMat).model.translation(
                            side * (roomW / 2f - 0.34f), 5.6f + dys[gi], sconceZ + (gi - 1) * 0.18f);
                    }
                    PointLight pl = new PointLight(0xffcf87, 0.45f, 11f, 1.8f, side * (roomW / 2f - 0.8f), 5.6f, sconceZ);
                    lights.add(pl);
                    sconceLights.add(pl);
                }
            }

            // Geometric gold ceiling ribs
            Mesh ribGeo = createBox(roomW - 1f, 0.06f, 0.08f);
            ownedMeshes.add(ribGeo);
            for (float z = -9f; z <= 8.01f; z += 4.2f) {
                addSharedNode(ribGeo, brassMat).model.translation(0f, roomH - 0.04f, z);
            }

            // Front-row lounge sofas
            for (float sx : new float[] { -3.8f, 3.8f }) {
                addNode(createBox(4.6f, 0.55f, 1.35f), reclinerMat).model.translation(sx, 0.35f, -7.2f);
                addNode(createBox(4.6f, 0.8f, 0.28f), reclinerMat).model.translation(sx, 0.85f, -6.65f);
            }

            // 4x6 VIP Teal Leather Recliners + Wood Tray Tables
            int rows = 4, cols = 6;
            Mesh bases = createBox(1.05f, 0.55f, 1.05f);
            Mesh backs = createBox(1.05f, 1.05f, 0.24f);
            Mesh trays = createBox(0.62f, 0.06f, 0.44f);
            List<Matrix4f> bMats = new ArrayList<>(rows * cols);
            List<Matrix4f> kMats = new ArrayList<>(rows * cols);
            List<Matrix4f> tMats = new ArrayList<>(rows * cols);

            for (int r = 0; r < rows; r++) {
                float rowY = r * 0.52f;
                float rowZ = -4.2f + r * 3.1f;
                addNode(createBox(15.2f, rowY + 0.06f, 3.0f), carpetMat).model.translation(0f, (rowY + 0.06f) / 2f, rowZ);
                for (int c = 0; c < cols; c++) {
                    float pairOffset = c < 2 ? -5.0f + c * 1.4f : c < 4 ? -1.0f + (c - 2) * 1.4f : 3.2f + (c - 4) * 1.4f;
                    bMats.add(new Matrix4f().translation(pairOffset, rowY + 0.38f, rowZ));
                    kMats.add(new Matrix4f().translation(pairOffset, rowY + 0.98f, rowZ + 0.42f).rotateX(-0.22f));
                    tMats.add(new Matrix4f().translation(pairOffset + 0.64f, rowY + 0.72f, rowZ - 0.15f));
                }
            }
            bases.setInstances(bMats);
            backs.setInstances(kMats);
            trays.setInstances(tMats);
            addNode(bases, reclinerMat);
            addNode(backs, reclinerMat);
            addNode(trays, trayMat);

            screenLightL = new PointLight(0x93c5fd, 1.8f, 22f, 1.4f, -4.5f, SCREEN_Y, SCREEN_Z + 1.6f);
            screenLightR = new PointLight(0x93c5fd, 1.8f, 22f, 1.4f, 4.5f, SCREEN_Y, SCREEN_Z + 1.6f);
            lights.add(screenLightL);
            lights.add(screenLightR);
        }

        @Override
        public void setScreenCurve(float curveAmount) {
            if (screenMesh != null) screenMesh.close();
            screenMesh = createCurvedScreen(SCREEN_W, SCREEN_H, curveAmount, 1.65f);
        }

        @Override
        public void setHouseLights(float level) {
            ambientIntensity = 0.12f + level * 0.95f;
            for (PointLight l : sconceLights) l.intensity = 0.15f + level * 1.3f;
        }

        @Override
        public void updateDynamicLights(float elapsedSec, ReflectionPipeline refl) {
            float reflScale = refl.reflectionIntensity;
            screenLightL.setColor(refl.leftColor);
            screenLightR.setColor(refl.rightColor);
            screenLightL.intensity = 1.6f * reflScale;
            screenLightR.intensity = 1.6f * reflScale;
        }
    }

    // =========================================================================
    // Environment 4: Neon Wave Theatre
    // =========================================================================
    private static final class NeonWaveEnvironment extends Environment {
        private static final float SCREEN_W = 17.0f;
        private static final float SCREEN_H = 9.56f;
        private static final float SCREEN_Y = 5.3f;
        private static final float SCREEN_Z = -12.0f;

        private final PointLight screenLightL;
        private final PointLight screenLightR;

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

            // Sculpted CatmullRom TubeGeometry wave reliefs + electric-blue LED halo
            List<Vector3f> waveCurve = Arrays.asList(
                new Vector3f(0f, -1.6f, -7.5f),
                new Vector3f(0f,  0.6f, -4.5f),
                new Vector3f(0f,  2.2f, -1.0f),
                new Vector3f(0f, -0.4f,  2.5f),
                new Vector3f(0f,  1.4f,  6.0f),
                new Vector3f(0f, -1.2f,  8.8f)
            );
            Mesh haloGeo = createTube(waveCurve, 64, 0.14f, 10);
            Mesh waveBodyGeo = createTube(waveCurve, 64, 0.42f, 12);
            ownedMeshes.add(haloGeo);
            ownedMeshes.add(waveBodyGeo);

            for (int side : new int[] { -1, 1 }) {
                addSharedNode(haloGeo, neonGlowMat).model.translation(side * (roomW / 2f - 0.1f), 5.6f, 0.5f);
                addSharedNode(waveBodyGeo, waveFaceMat).model.translation(side * (roomW / 2f - 0.28f), 5.6f, 0.5f);
                lights.add(new PointLight(0x2563eb, 2.4f, 18f, 1.5f, side * (roomW / 2f - 1.5f), 5.8f, -1.0f));
            }

            // Overhead recessed spotlight array (4x10)
            int spotRows = 4, spotCols = 10;
            Mesh spots = createCircle(0.11f, 10);
            List<Matrix4f> spotMats = new ArrayList<>(spotRows * spotCols);
            for (int r = 0; r < spotRows; r++) {
                for (int c = 0; c < spotCols; c++) {
                    spotMats.add(new Matrix4f()
                        .translation((c - (spotCols - 1) / 2.0f) * 1.9f, roomH - 0.04f, -10.5f + r * 5.2f)
                        .rotateX((float) Math.PI / 2f));
                }
            }
            spots.setInstances(spotMats);
            addNode(spots, downlightMat);

            // 6x14 Navy cinema seats on warm amber-lit risers
            int rowCount = 6, seatsPerRow = 14;
            Mesh backs = createBox(0.64f, 0.88f, 0.16f);
            Mesh cushions = createBox(0.64f, 0.18f, 0.58f);
            List<Matrix4f> bMats = new ArrayList<>(rowCount * seatsPerRow);
            List<Matrix4f> cMats = new ArrayList<>(rowCount * seatsPerRow);

            for (int r = 0; r < rowCount; r++) {
                float rowY = r * 0.54f;
                float rowZ = -6.2f + r * 2.45f;
                addNode(createBox(17.2f, rowY + 0.06f, 2.4f), stairAmberMat).model.translation(0f, (rowY + 0.06f) / 2f, rowZ);
                for (int s = 0; s < seatsPerRow; s++) {
                    float sx = (s - (seatsPerRow - 1) / 2.0f) * 1.06f;
                    cMats.add(new Matrix4f().translation(sx, rowY + 0.42f, rowZ));
                    bMats.add(new Matrix4f().translation(sx, rowY + 0.86f, rowZ + 0.25f).rotateX(-0.18f));
                }
            }
            backs.setInstances(bMats);
            cushions.setInstances(cMats);
            addNode(backs, navySeatMat);
            addNode(cushions, navySeatMat);

            screenLightL = new PointLight(0x93c5fd, 2.0f, 26f, 1.35f, -5.0f, SCREEN_Y, SCREEN_Z + 1.8f);
            screenLightR = new PointLight(0x93c5fd, 2.0f, 26f, 1.35f, 5.0f, SCREEN_Y, SCREEN_Z + 1.8f);
            lights.add(screenLightL);
            lights.add(screenLightR);
        }

        @Override
        public void setScreenCurve(float curveAmount) {
            if (screenMesh != null) screenMesh.close();
            screenMesh = createCurvedScreen(SCREEN_W, SCREEN_H, curveAmount, 1.65f);
        }

        @Override
        public void setHouseLights(float level) {
            ambientIntensity = 0.18f + level * 1.05f;
        }

        @Override
        public void updateDynamicLights(float elapsedSec, ReflectionPipeline refl) {
            float reflScale = refl.reflectionIntensity;
            screenLightL.setColor(refl.leftColor);
            screenLightR.setColor(refl.rightColor);
            screenLightL.intensity = 1.6f * reflScale;
            screenLightR.intensity = 1.6f * reflScale;
        }
    }
}
