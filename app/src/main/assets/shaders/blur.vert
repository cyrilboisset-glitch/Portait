#version 300 es
// Un seul triangle plein écran généré à partir de gl_VertexID (aucun tampon de sommets nécessaire).
out vec2 vUv;
void main() {
    vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    vUv = p;
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}
