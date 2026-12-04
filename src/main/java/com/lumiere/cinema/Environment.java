package com.lumiere.cinema;

import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * Base representation of a 3D cinema environment (IMAX Theatre, Forest Campfire, VIP Lounge, Neon Wave).
 */
public abstract class Environment implements AutoCloseable {
    public final List<CinemaScene3D.RenderNode> nodes = new ArrayList<>();
    public final List<CinemaScene3D.Mesh> ownedMeshes = new ArrayList<>();
    public final List<CinemaScene3D.PointLight> lights = new ArrayList<>();

    public CinemaScene3D.Mesh screenMesh;
    public final Matrix4f screenModel = new Matrix4f();

    public CinemaScene3D.Mesh beamMesh;
    public final Matrix4f beamModel = new Matrix4f();
    public final Vector3f beamColor = new Vector3f(0.58f, 0.77f, 0.99f);
    public float beamOpacity = 0.11f;

    public final Vector3f backgroundColor = new Vector3f(0.01f, 0.01f, 0.02f);
    public final Vector3f ambientColor = new Vector3f(0.11f, 0.13f, 0.19f);
    public float ambientIntensity = 0.28f;

    public final Vector3f fogColor = new Vector3f(0f, 0f, 0f);
    public float fogDensity = 0.0f;

    public final Vector3f screenCenter = new Vector3f(0f, 5.4f, -12.2f);
    public final Vector2f screenHalfSize = new Vector2f(8.8f, 4.95f);

    protected CinemaScene3D.RenderNode addNode(CinemaScene3D.Mesh mesh, CinemaScene3D.Material mat) {
        ownedMeshes.add(mesh);
        CinemaScene3D.RenderNode n = new CinemaScene3D.RenderNode(mesh, mat);
        nodes.add(n);
        return n;
    }

    protected CinemaScene3D.RenderNode addSharedNode(CinemaScene3D.Mesh mesh, CinemaScene3D.Material mat) {
        CinemaScene3D.RenderNode n = new CinemaScene3D.RenderNode(mesh, mat);
        nodes.add(n);
        return n;
    }

    public abstract void setScreenCurve(float curveAmount);
    public abstract void setHouseLights(float level);
    public abstract void updateDynamicLights(float elapsedSec, ReflectionPipeline refl);

    @Override
    public void close() {
        for (CinemaScene3D.Mesh m : ownedMeshes) m.close();
        if (screenMesh != null) screenMesh.close();
        if (beamMesh != null) beamMesh.close();
    }
}
