package com.lumiere.vr.cinema;

import com.lumiere.vr.math.Math3D.Mat4;
import com.lumiere.vr.math.Math3D.Vec2;
import com.lumiere.vr.math.Math3D.Vec3;

import java.util.ArrayList;
import java.util.List;

public abstract class Environment {
    public final List<CinemaScene3D.RenderNode> nodes = new ArrayList<>();
    public final List<CinemaScene3D.PointLight> lights = new ArrayList<>();

    public CinemaScene3D.Mesh screenMesh;
    public final Mat4 screenModel = new Mat4();

    public CinemaScene3D.Mesh beamMesh;
    public final Mat4 beamModel = new Mat4();
    public final Vec3 beamColor = new Vec3(0.58f, 0.77f, 0.99f);
    public float beamOpacity = 0.11f;

    public final Vec3 backgroundColor = new Vec3(0.012f, 0.012f, 0.024f);
    public final Vec3 ambientColor = new Vec3(0.106f, 0.125f, 0.188f);
    public float ambientIntensity = 0.28f;
    public final Vec3 fogColor = new Vec3(0f, 0f, 0f);
    public float fogDensity = 0f;

    public final Vec3 screenCenter = new Vec3(0f, 5.4f, -12.2f);
    public final Vec2 screenHalfSize = new Vec2(8.8f, 4.95f);

    protected CinemaScene3D.RenderNode addNode(CinemaScene3D.Mesh mesh, CinemaScene3D.Material mat) {
        CinemaScene3D.RenderNode n = new CinemaScene3D.RenderNode(mesh, mat);
        nodes.add(n);
        return n;
    }

    public abstract void setScreenCurve(float curveAmount);
    public abstract void setHouseLights(float level);
    public abstract void updateDynamicLights(float elapsedSec, ReflectionPipeline refl);
}
