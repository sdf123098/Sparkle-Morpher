package com.micaftic.morpher.client.texture;

import com.micaftic.morpher.core.compat.oculus.ShadersTextureType;

import java.util.Map;

public interface ITextureMap {
    Map<ShadersTextureType, OuterFileTexture> getSuffixTextures();
}
