package io.github.theodoremeyer.simplevoicegeyser.core.api.sender;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SkinTextureTest {
    @Test
    void acceptsOnlyMinecraftTextureUrls() {
        assertEquals("abcdef12", SkinTexture.fromUrl("http://textures.minecraft.net/texture/ABCDEF12"));
        assertEquals("a", SkinTexture.fromUrl("https://textures.minecraft.net/texture/a"));
        assertNull(SkinTexture.fromUrl(null));
        assertNull(SkinTexture.fromUrl("https://textures.minecraft.net.evil.example/texture/abc"));
        assertNull(SkinTexture.fromUrl("https://textures.minecraft.net/texture/abc?x=1"));
        assertNull(SkinTexture.fromUrl("https://textures.minecraft.net/texture/../abc"));
        assertNull(SkinTexture.fromUrl("https://textures.minecraft.net:443/texture/abc"));
        assertNull(SkinTexture.fromUrl("https://textures.minecraft.net/texture/" + "a".repeat(65)));
        assertNull(SkinTexture.fromUrl("https://textures.minecraft.net/texture/not-hex"));
    }
}
