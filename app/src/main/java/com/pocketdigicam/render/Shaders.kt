package com.pocketdigicam.render

/** GLSL sources. The vertex shader places a quad; fragment shaders do the per-pixel work. */
object Shaders {
    /** Shared vertex shader. uRect = (offsetX, offsetY, scaleX, scaleY) in clip space. */
    const val VERTEX = """
#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aUv;
uniform vec4 uRect;
out vec2 vUv;
void main() {
    vUv = aUv;
    gl_Position = vec4(aPos * uRect.zw + uRect.xy, 0.0, 1.0);
}
"""

    /** Draws the camera's external texture unmodified. Used by the milestone-1 passthrough. */
    const val PASSTHROUGH_OES = """
#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in vec2 vUv;
uniform samplerExternalOES uTex;
uniform mat4 uTexMatrix;
out vec4 fragColor;
void main() {
    fragColor = texture(uTex, (uTexMatrix * vec4(vUv, 0.0, 1.0)).xy);
}
"""
}
