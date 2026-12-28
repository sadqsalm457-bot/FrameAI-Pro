#version 300 es
precision highp float;

layout(location = 0) in vec4 aPosition;
layout(location = 1) in vec2 aTexCoord;

uniform mat4 uTexMatrix;
uniform mat4 uVertexMatrix;

out vec2 vScreenUv;
out vec2 vTexCoord;

void main() {
    gl_Position = uVertexMatrix * aPosition;
    vScreenUv = aTexCoord;
    vTexCoord = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
}
