package com.lumiere.vr.math;

import android.opengl.Matrix;

/**
 * Lightweight 3D Vector & 4x4 Matrix helpers backed by android.opengl.Matrix.
 */
public final class Math3D {

    public static final class Vec2 {
        public float x, y;
        public Vec2(float x, float y) { this.x = x; this.y = y; }
        public Vec2 set(float x, float y) { this.x = x; this.y = y; return this; }
        public Vec2 set(Vec2 o) { this.x = o.x; this.y = o.y; return this; }
    }

    public static final class Vec3 {
        public float x, y, z;
        public Vec3() {}
        public Vec3(float x, float y, float z) { this.x = x; this.y = y; this.z = z; }
        public Vec3(Vec3 o) { this.x = o.x; this.y = o.y; this.z = o.z; }

        public Vec3 set(float x, float y, float z) { this.x = x; this.y = y; this.z = z; return this; }
        public Vec3 set(Vec3 o) { this.x = o.x; this.y = o.y; this.z = o.z; return this; }

        public Vec3 add(Vec3 o) { x += o.x; y += o.y; z += o.z; return this; }
        public Vec3 sub(Vec3 o) { x -= o.x; y -= o.y; z -= o.z; return this; }
        public Vec3 mul(float s) { x *= s; y *= s; z *= s; return this; }

        public Vec3 normalize() {
            float len = (float) Math.sqrt(x * x + y * y + z * z);
            if (len > 1e-6f) { x /= len; y /= len; z /= len; }
            return this;
        }

        public float dot(Vec3 o) {
            return x * o.x + y * o.y + z * o.z;
        }

        public Vec3 cross(Vec3 o, Vec3 dst) {
            float cx = y * o.z - z * o.y;
            float cy = z * o.x - x * o.z;
            float cz = x * o.y - y * o.x;
            return dst.set(cx, cy, cz);
        }

        public Vec3 lerp(Vec3 target, float t) {
            x += (target.x - x) * t;
            y += (target.y - y) * t;
            z += (target.z - z) * t;
            return this;
        }
    }

    public static final class Mat4 {
        public final float[] m = new float[16];

        public Mat4() { identity(); }

        public Mat4 identity() {
            Matrix.setIdentityM(m, 0);
            return this;
        }

        public Mat4 set(Mat4 o) {
            System.arraycopy(o.m, 0, m, 0, 16);
            return this;
        }

        public Mat4 translation(float x, float y, float z) {
            Matrix.setIdentityM(m, 0);
            Matrix.translateM(m, 0, x, y, z);
            return this;
        }

        public Mat4 translate(float x, float y, float z) {
            Matrix.translateM(m, 0, x, y, z);
            return this;
        }

        public Mat4 rotateX(float rad) {
            Matrix.rotateM(m, 0, (float) Math.toDegrees(rad), 1f, 0f, 0f);
            return this;
        }

        public Mat4 rotateY(float rad) {
            Matrix.rotateM(m, 0, (float) Math.toDegrees(rad), 0f, 1f, 0f);
            return this;
        }

        public Mat4 rotateZ(float rad) {
            Matrix.rotateM(m, 0, (float) Math.toDegrees(rad), 0f, 0f, 1f);
            return this;
        }

        public Mat4 scale(float s) {
            Matrix.scaleM(m, 0, s, s, s);
            return this;
        }

        public Mat4 scale(float sx, float sy, float sz) {
            Matrix.scaleM(m, 0, sx, sy, sz);
            return this;
        }

        public Mat4 perspective(float fovDeg, float aspect, float near, float far) {
            Matrix.perspectiveM(m, 0, fovDeg, aspect, near, far);
            return this;
        }

        public Mat4 lookAt(Vec3 eye, Vec3 center, Vec3 up) {
            Matrix.setLookAtM(m, 0, eye.x, eye.y, eye.z, center.x, center.y, center.z, up.x, up.y, up.z);
            return this;
        }

        public Mat4 mul(Mat4 rhs, Mat4 dst) {
            Matrix.multiplyMM(dst.m, 0, m, 0, rhs.m, 0);
            return dst;
        }
    }

    private Math3D() {}
}
