package dev.yachiyoc.module.impl.tools.structure;

import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.launch.knot.Knot;

/** Run the integration fixtures with the same world-generation mixins as the client, without a window. */
public final class StructureFinderTest {
    public static void main(String[] args) throws Exception {
        ClassLoader loader = new Knot(EnvType.CLIENT).init(new String[]{"--gameDir", "."});
        loader.loadClass("dev.yachiyoc.module.impl.tools.structure.StructureFixtures").getMethod("run").invoke(null);
    }
}
