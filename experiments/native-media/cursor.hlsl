// The viewport is limited to the visible part of the cursor on the raw DXGI surface.
float4 vertex(uint id : SV_VertexID) : SV_Position {
    return float4(id == 1 ? 3 : -1, id == 2 ? -3 : 1, 0, 1);
}

Texture2D<float4> background : register(t0);
Texture2D<float4> shape : register(t1);
cbuffer Layout : register(b0) {
    int2 patchOrigin;
    int2 pointerOrigin;
    int2 desktopSize;
    uint rotation;
    uint masked;
};

float4 pixel(float4 position : SV_Position) : SV_Target {
    int2 q = int2(position.xy);
    // Invert the viewport transform used for clipping, before the video processor rotates/scales.
    int2 p = q;
    if (rotation == 1) p = int2(desktopSize.x - 1 - q.y, q.x);
    if (rotation == 2) p = desktopSize - 1 - q;
    if (rotation == 3) p = int2(q.y, desktopSize.y - 1 - q.x);
    float4 fg = shape.Load(int3(p - pointerOrigin, 0));
    float3 bg = background.Load(int3(q - patchOrigin, 0)).rgb;
    if (!masked) return float4(lerp(bg, fg.rgb, fg.a), 1);
    uint3 bits = (uint3)round(255 * fg.rgb);
    if (fg.a != 0) bits ^= (uint3)round(255 * bg);
    return float4(bits / 255.0, 1);
}
