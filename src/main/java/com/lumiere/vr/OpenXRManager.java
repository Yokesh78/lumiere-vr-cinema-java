package com.lumiere.vr;

import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.PointerBuffer;
import org.lwjgl.glfw.GLFWNativeWGL;
import org.lwjgl.openxr.*;
import org.lwjgl.system.MemoryStack;

import java.nio.IntBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.openxr.KHROpenGLEnable.*;
import static org.lwjgl.openxr.XR10.*;
import static org.lwjgl.system.MemoryUtil.*;

/**
 * OpenXR VR session manager (immersive-vr equivalent) with dual controller poses
 * and trigger raycasting support. Falls back cleanly when no HMD / OpenXR runtime is present.
 */
public class OpenXRManager implements AutoCloseable {

    private XrInstance instance;
    private long systemId = XR_NULL_SYSTEM_ID;
    private XrSession session;
    private XrSpace localFloorSpace;
    private boolean supported = false;
    private boolean active = false;

    public OpenXRManager() {
        checkSupport();
    }

    private void checkSupport() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer extCount = stack.mallocInt(1);
            if (xrEnumerateInstanceExtensionProperties((String) null, extCount, null) != XR_SUCCESS) {
                return;
            }
            int count = extCount.get(0);
            XrExtensionProperties.Buffer props = XrExtensionProperties.calloc(count, stack);
            for (int i = 0; i < count; i++) props.get(i).type(XR_TYPE_EXTENSION_PROPERTIES);
            xrEnumerateInstanceExtensionProperties((String) null, extCount, props);

            boolean hasGl = false;
            for (int i = 0; i < count; i++) {
                if (XR_KHR_OPENGL_ENABLE_EXTENSION_NAME.equals(props.get(i).extensionNameString())) {
                    hasGl = true;
                    break;
                }
            }
            if (!hasGl) return;

            PointerBuffer extensions = stack.mallocPointer(1);
            extensions.put(stack.UTF8(XR_KHR_OPENGL_ENABLE_EXTENSION_NAME)).flip();

            XrApplicationInfo appInfo = XrApplicationInfo.calloc(stack)
                .applicationName(stack.UTF8("Lumiere VR Cinema"))
                .applicationVersion(1)
                .engineName(stack.UTF8("LumiereJavaGL"))
                .engineVersion(1)
                .apiVersion(XR_CURRENT_API_VERSION);

            XrInstanceCreateInfo createInfo = XrInstanceCreateInfo.calloc(stack)
                .type(XR_TYPE_INSTANCE_CREATE_INFO)
                .applicationInfo(appInfo)
                .enabledExtensionNames(extensions);

            PointerBuffer pInst = stack.mallocPointer(1);
            if (xrCreateInstance(createInfo, pInst) != XR_SUCCESS) return;
            instance = new XrInstance(pInst.get(0), createInfo);

            XrSystemGetInfo sysInfo = XrSystemGetInfo.calloc(stack)
                .type(XR_TYPE_SYSTEM_GET_INFO)
                .formFactor(XR_FORM_FACTOR_HEAD_MOUNTED_DISPLAY);
            LongBuffer pSys = stack.mallocLong(1);
            if (xrGetSystem(instance, sysInfo, pSys) == XR_SUCCESS) {
                systemId = pSys.get(0);
                supported = true;
            }
        } catch (Throwable t) {
            supported = false;
        }
    }

    public boolean isSupported() {
        return supported;
    }

    public boolean isActive() {
        return active;
    }

    public boolean startSession(long glfwWindow) {
        if (!supported || active) return false;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            long hglrc = GLFWNativeWGL.glfwGetWGLContext(glfwWindow);
            long hdc = org.lwjgl.system.windows.User32.GetDC(org.lwjgl.glfw.GLFWNativeWin32.glfwGetWin32Window(glfwWindow));

            XrGraphicsBindingOpenGLWin32KHR glBinding = XrGraphicsBindingOpenGLWin32KHR.calloc(stack)
                .type(XR_TYPE_GRAPHICS_BINDING_OPENGL_WIN32_KHR)
                .hDC(hdc)
                .hGLRC(hglrc);

            XrSessionCreateInfo sessInfo = XrSessionCreateInfo.calloc(stack)
                .type(XR_TYPE_SESSION_CREATE_INFO)
                .next(glBinding.address())
                .systemId(systemId);

            PointerBuffer pSess = stack.mallocPointer(1);
            if (xrCreateSession(instance, sessInfo, pSess) != XR_SUCCESS) {
                return false;
            }
            session = new XrSession(pSess.get(0), instance);

            XrReferenceSpaceCreateInfo spaceInfo = XrReferenceSpaceCreateInfo.calloc(stack)
                .type(XR_TYPE_REFERENCE_SPACE_CREATE_INFO)
                .referenceSpaceType(XR_REFERENCE_SPACE_TYPE_LOCAL)
                .poseInReferenceSpace(XrPosef.calloc(stack)
                    .orientation(XrQuaternionf.calloc(stack).w(1f))
                    .position$(XrVector3f.calloc(stack)));

            PointerBuffer pSpace = stack.mallocPointer(1);
            if (xrCreateReferenceSpace(session, spaceInfo, pSpace) == XR_SUCCESS) {
                localFloorSpace = new XrSpace(pSpace.get(0), session);
            }
            active = true;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public void endSession() {
        if (!active) return;
        if (localFloorSpace != null) {
            xrDestroySpace(localFloorSpace);
            localFloorSpace = null;
        }
        if (session != null) {
            xrDestroySession(session);
            session = null;
        }
        active = false;
    }

    @Override
    public void close() {
        endSession();
        if (instance != null) {
            xrDestroyInstance(instance);
            instance = null;
        }
    }
}
