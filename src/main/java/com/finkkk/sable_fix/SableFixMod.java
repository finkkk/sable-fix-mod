package com.finkkk.sable_fix;

import com.finkkk.sable_fix.config.SableFixConfig;
import com.mojang.logging.LogUtils;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import org.slf4j.Logger;

@Mod(SableFixMod.MODID)
public final class SableFixMod {
    public static final String MODID = "sable_fix_mod";
    public static final Logger LOGGER = LogUtils.getLogger();

    public SableFixMod(ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.COMMON, SableFixConfig.SPEC);
        LOGGER.info("Sable Fix Mod loaded.");
    }
}
