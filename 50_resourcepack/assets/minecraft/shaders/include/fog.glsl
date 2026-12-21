#ifndef MINECRAFT_FOG_GLSL
#define MINECRAFT_FOG_GLSL

layout(std140) uniform Fog {
    vec4 FogColor;
    float FogEnvironmentalStart;
    float FogEnvironmentalEnd;
    float FogRenderDistanceStart;
    float FogRenderDistanceEnd;
    float FogSkyEnd;
    float FogCloudsEnd;
};

float linear_fog_value(float vertexDistance, float fogStart, float fogEnd) {
    if (vertexDistance <= fogStart) {
        return 0.0;
    } else if (vertexDistance >= fogEnd) {
        return 1.0;
    }
    return (vertexDistance - fogStart) / (fogEnd - fogStart);
}

float total_fog_value(float sphericalVertexDistance, float cylindricalVertexDistance, float environmentalStart, float environmantalEnd, float renderDistanceStart, float renderDistanceEnd) {
    return max(
        linear_fog_value(sphericalVertexDistance, environmentalStart, environmantalEnd),
        linear_fog_value(cylindricalVertexDistance, renderDistanceStart, renderDistanceEnd)
    );
}

vec4 apply_fog(vec4 inColor, float sphericalVertexDistance, float cylindricalVertexDistance, float environmentalStart, float environmantalEnd, float renderDistanceStart, float renderDistanceEnd, vec4 fogColor) {
    // AstralRecord Stella Seed: restrict visible frontier smoothly into celestial mist
    // only inside the dedicated astralrecord:stella_seed biome fog marker (#154B4A, noon-paused).
    const vec3 STELLA_SEED_FOG_MARKER = vec3(21.0 / 255.0, 75.0 / 255.0, 74.0 / 255.0);
    float markerDelta = length(fogColor.rgb - STELLA_SEED_FOG_MARKER);
    float envStart = environmentalStart;
    float envEnd = environmantalEnd;
    float rdStart = renderDistanceStart;
    float rdEnd = renderDistanceEnd;
    vec4 effectiveFog = fogColor;
    if (markerDelta < 0.035) {
        envStart = min(envStart, 18.0);
        envEnd = min(envEnd, 32.0);
        rdStart = min(rdStart, 16.0);
        rdEnd = min(rdEnd, 28.0);
        effectiveFog = vec4(mix(fogColor.rgb, vec3(0.05, 0.16, 0.19), 0.35), 1.0);
    }
    float fogValue = total_fog_value(sphericalVertexDistance, cylindricalVertexDistance, envStart, envEnd, rdStart, rdEnd);
    return vec4(mix(inColor.rgb, effectiveFog.rgb, fogValue * effectiveFog.a), inColor.a);
}

float fog_spherical_distance(vec3 pos) {
    return length(pos);
}

float fog_cylindrical_distance(vec3 pos) {
    float distXZ = length(pos.xz);
    float distY = abs(pos.y);
    return max(distXZ, distY);
}

#endif
