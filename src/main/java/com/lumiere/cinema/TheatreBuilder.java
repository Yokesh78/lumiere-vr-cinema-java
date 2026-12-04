package com.lumiere.cinema;

import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

import static com.lumiere.cinema.CinemaScene3D.*;

/**
 * Env 1: Luxury IMAX-style Cinema Theatre with real-time wall/ceiling/floor movie reflections,
 * 6x12 tiered velvet seats, 64 angled walnut acoustic slats, coffered ceiling, amber step LEDs,
 * and volumetric projector beam.
 */
public class TheatreBuilder {

    public static final Vector3f SEAT_FRONT = new Vector3f(0f, 1.45f, -4.2f);
    public static final Vector3f SEAT_SWEET = new Vector3f(0f, 2.35f, 1.4f);
    public static final Vector3f SEAT_BALCONY = new Vector3f(0f, 4.15f, 7.6f);

    private static final float SCREEN_W = 17.6f;
    private static final float SCREEN_H = 9.9f;
    private static final float SCREEN_CENTER_Y = 5.4f;
    private static final float SCREEN_Z = -12.2f;

    public static Environment build() {
        return new ImaxEnvironment();
    }

    private static final class ImaxEnvironment extends Environment {
        private final Material lensMat;
        private final PointLight houseLightLeft;
        private final PointLight houseLightRight;
        private final PointLight screenLightLeft;
        private final PointLight screenLightRight;

        ImaxEnvironment() {
            backgroundColor.set(0.012f, 0.012f, 0.024f);
            ambientColor.set(0.106f, 0.125f, 0.188f);
            ambientIntensity = 0.28f;
            screenCenter.set(0f, SCREEN_CENTER_Y, SCREEN_Z);
            screenHalfSize.set(SCREEN_W / 2f, SCREEN_H / 2f);

            Material wallFabricMat = new Material(0x15171e, 0.82f, 0.05f, 1.25f, 0.35f);
            Material acousticSlatMat = new Material(0x2a1f19, 0.28f, 0.18f, 1.0f, 1.35f);
            Material ceilingMat = new Material(0x101218, 0.72f, 0.08f, 1.35f, 0.55f);
            Material polishedAisleMat = new Material(0x12141a, 0.42f, 0.15f, 0.35f, 0.45f);
            Material stageApronMat = new Material(0x0b0c10, 0.82f, 0.04f, 0.16f, 0.10f);
            Material carpetMat = new Material(0x18131a, 0.90f, 0.02f, 0.9f, 0.15f);
            Material velvetSeatMat = new Material(0x3b131e, 0.75f, 0.05f, 1.05f, 0.4f);
            Material seatTrimMat = new Material(0x22252e, 0.25f, 0.70f, 0.5f, 1.4f);
            Material velvetMaskMat = new Material(0x050507, 0.95f, 0.00f, 0.0f, 0.0f);

            // 1. Curved Screen + Frame + Stage Apron
            screenMesh = createCurvedScreen(SCREEN_W, SCREEN_H, 0.35f, 1.65f);
            screenModel.translation(0f, SCREEN_CENTER_Y, SCREEN_Z);

            Mesh frameGeo = createBox(SCREEN_W + 1.2f, 0.6f, 0.22f);
            ownedMeshes.add(frameGeo);
            addSharedNode(frameGeo, velvetMaskMat).model.translation(0f, SCREEN_CENTER_Y + SCREEN_H / 2f + 0.3f, SCREEN_Z + 0.2f);
            addSharedNode(frameGeo, velvetMaskMat).model.translation(0f, SCREEN_CENTER_Y - SCREEN_H / 2f - 0.3f, SCREEN_Z + 0.2f);

            addNode(createBox(22f, 0.55f, 4.2f), stageApronMat).model.translation(0f, 0.25f, SCREEN_Z + 1.6f);

            // 2. Theatre Shell
            float roomW = 22f, roomH = 12.2f, roomLen = 26f, roomCenterZ = -0.5f;
            Mesh sideWallGeo = createPlane(roomLen, roomH);
            ownedMeshes.add(sideWallGeo);
            addSharedNode(sideWallGeo, wallFabricMat).model.translation(-roomW / 2f, roomH / 2f, roomCenterZ).rotateY((float) Math.PI / 2f);
            addSharedNode(sideWallGeo, wallFabricMat).model.translation(roomW / 2f, roomH / 2f, roomCenterZ).rotateY((float) -Math.PI / 2f);

            addNode(createPlane(roomW, roomH), velvetMaskMat).model.translation(0f, roomH / 2f, SCREEN_Z - 0.5f);
            addNode(createPlane(roomW, roomH), wallFabricMat).model.translation(0f, roomH / 2f, roomCenterZ + roomLen / 2f).rotateY((float) Math.PI);
            addNode(createPlane(roomW, roomLen), ceilingMat).model.translation(0f, roomH, roomCenterZ).rotateX((float) Math.PI / 2f);

            // Coffered ceiling beams
            Mesh beamGeo = createBox(roomW - 0.4f, 0.28f, 0.42f);
            ownedMeshes.add(beamGeo);
            for (float z = -10f; z <= 10.01f; z += 3.3f) {
                addSharedNode(beamGeo, acousticSlatMat).model.translation(0f, roomH - 0.14f, z);
            }

            // 64 Vertical acoustic walnut slats (Instanced)
            Mesh slats = createBox(0.14f, roomH - 1.2f, 0.24f);
            List<Matrix4f> slatMats = new ArrayList<>();
            for (int i = 0; i < 32; i++) {
                float z = -11.0f + i * 0.72f;
                slatMats.add(new Matrix4f().translation(-roomW / 2f + 0.16f, roomH / 2f, z).rotateY(0.22f));
                slatMats.add(new Matrix4f().translation(roomW / 2f - 0.16f, roomH / 2f, z).rotateY(-0.22f));
            }
            slats.setInstances(slatMats);
            addNode(slats, acousticSlatMat);

            // Polished dark aisle floor
            addNode(createPlane(roomW, roomLen), polishedAisleMat).model.translation(0f, 0f, roomCenterZ).rotateX((float) -Math.PI / 2f);

            // 3. Tiered Stadium Risers, Amber Step LEDs & 6x12 Velvet Cinema Seats
            int rowCount = 6, seatsPerRow = 12;
            Mesh seatBacks = createBox(0.68f, 0.86f, 0.16f);
            Mesh seatCushions = createBox(0.68f, 0.18f, 0.62f);
            Mesh armrests = createBox(0.11f, 0.14f, 0.56f);
            List<Matrix4f> backMats = new ArrayList<>(rowCount * seatsPerRow);
            List<Matrix4f> cushMats = new ArrayList<>(rowCount * seatsPerRow);
            List<Matrix4f> armMats = new ArrayList<>(rowCount * seatsPerRow * 2);

            Material stepLedMat = Material.basic(0xffa94d, 1.0f);
            Mesh stepLedGeo = createBox(0.55f, 0.035f, 0.06f);
            ownedMeshes.add(stepLedGeo);

            for (int r = 0; r < rowCount; r++) {
                float rowY = r * 0.55f;
                float rowZ = -6.2f + r * 2.55f;
                float riserH = rowY + 0.05f;
                addNode(createBox(15.6f, riserH, 2.5f), carpetMat).model.translation(0f, riserH / 2f, rowZ);
                addSharedNode(stepLedGeo, stepLedMat).model.translation(-7.9f, rowY + 0.04f, rowZ - 1.15f);
                addSharedNode(stepLedGeo, stepLedMat).model.translation(7.9f, rowY + 0.04f, rowZ - 1.15f);

                for (int s = 0; s < seatsPerRow; s++) {
                    float seatX = (s - (seatsPerRow - 1) / 2.0f) * 1.14f;
                    cushMats.add(new Matrix4f().translation(seatX, rowY + 0.42f, rowZ));
                    backMats.add(new Matrix4f().translation(seatX, rowY + 0.85f, rowZ + 0.28f).rotateX(-0.18f));
                    armMats.add(new Matrix4f().translation(seatX - 0.38f, rowY + 0.58f, rowZ + 0.02f));
                    armMats.add(new Matrix4f().translation(seatX + 0.38f, rowY + 0.58f, rowZ + 0.02f));
                }
            }
            seatBacks.setInstances(backMats);
            seatCushions.setInstances(cushMats);
            armrests.setInstances(armMats);
            addNode(seatBacks, velvetSeatMat);
            addNode(seatCushions, velvetSeatMat);
            addNode(armrests, seatTrimMat);

            // 4. Rear Projection Booth & Volumetric Light Beam
            addNode(createPlane(3.2f, 1.1f), Material.basic(0x161924, 1f))
                .model.translation(0f, 7.6f, roomCenterZ + roomLen / 2f - 0.06f).rotateY((float) Math.PI);
            lensMat = Material.basic(0xdbeafe, 1f);
            addNode(createCircle(0.18f, 24), lensMat)
                .model.translation(0f, 7.6f, roomCenterZ + roomLen / 2f - 0.12f).rotateY((float) Math.PI);

            float beamLength = 23.0f;
            beamMesh = createCone(8.5f, beamLength, 32, true);
            Vector3f boothPos = new Vector3f(0f, 7.6f, roomCenterZ + roomLen / 2f - 0.2f);
            Vector3f beamDir = new Vector3f(0f, SCREEN_CENTER_Y, SCREEN_Z).sub(boothPos).normalize();
            beamModel.identity()
                .translate(boothPos)
                .rotateTowards(beamDir, new Vector3f(0f, 1f, 0f))
                .rotateX((float) (-Math.PI / 2f))
                .translate(0f, -beamLength / 2f, 0f);

            // 5. Lights
            houseLightLeft = new PointLight(0xffd2a6, 0.35f, 22f, 1.6f, -7.5f, 9.5f, 0f);
            houseLightRight = new PointLight(0xffd2a6, 0.35f, 22f, 1.6f, 7.5f, 9.5f, 0f);
            screenLightLeft = new PointLight(0x93c5fd, 2.2f, 26f, 1.35f, -5.2f, SCREEN_CENTER_Y, SCREEN_Z + 1.8f);
            screenLightRight = new PointLight(0x93c5fd, 2.2f, 26f, 1.35f, 5.2f, SCREEN_CENTER_Y, SCREEN_Z + 1.8f);
            lights.add(houseLightLeft);
            lights.add(houseLightRight);
            lights.add(screenLightLeft);
            lights.add(screenLightRight);
        }

        @Override
        public void setScreenCurve(float curveAmount) {
            if (screenMesh != null) screenMesh.close();
            screenMesh = createCurvedScreen(SCREEN_W, SCREEN_H, curveAmount, 1.65f);
        }

        @Override
        public void setHouseLights(float level) {
            ambientIntensity = 0.08f + level * 1.1f;
            houseLightLeft.intensity = level * 2.2f;
            houseLightRight.intensity = level * 2.2f;
        }

        @Override
        public void updateDynamicLights(float elapsedSec, ReflectionPipeline refl) {
            float reflScale = refl.reflectionIntensity;
            screenLightLeft.setColor(refl.leftColor);
            screenLightRight.setColor(refl.rightColor);
            screenLightLeft.intensity = 1.6f * reflScale;
            screenLightRight.intensity = 1.6f * reflScale;

            beamColor.set(refl.averageColor);
            beamOpacity = 0.06f + 0.06f * reflScale;
            lensMat.color.set(refl.averageColor).lerp(new Vector3f(1f, 1f, 1f), 0.35f);
        }
    }
}
