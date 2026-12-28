package io.github.resetsai.witherstorm.flex;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.resetsai.witherstorm.flex.volume.StormColumn;
import io.github.resetsai.witherstorm.flex.volume.StormVolume;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Versioned, zero-offset material dimension. Generation runs only for requested missing chunks.
 * A generated section belongs to vanilla forever, including player edits, air and block entities.
 */
public final class StormGenerator extends FlatLevelSource {
    public static final ResourceKey<Level> KEY=ResourceKey.create(Registries.DIMENSION,
            ResourceLocation.fromNamespaceAndPath("witherstorm","body_v1"));
    private static final MapCodec<StormGenerator> V1=RecordCodecBuilder.mapCodec(instance->instance
            .group(FlatLevelGeneratorSettings.CODEC.fieldOf("settings").forGetter(StormGenerator::settings))
            .apply(instance,instance.stable(StormGenerator::new)));
    private static final DeferredRegister<MapCodec<? extends ChunkGenerator>> TYPES=
            DeferredRegister.create(Registries.CHUNK_GENERATOR,"witherstorm");

    static void register(IEventBus bus) {
        TYPES.register("body_v1",()->V1);
        TYPES.register(bus);
    }

    private StormGenerator(FlatLevelGeneratorSettings settings) { super(settings); }

    @Override protected MapCodec<? extends ChunkGenerator> codec() { return V1; }
    @Override public int getMinY() { return StormColumn.LOW; }
    @Override public int getGenDepth() { return StormColumn.HIGH-StormColumn.LOW; }
    @Override public int getSeaLevel() { return StormColumn.LOW; }
    @Override public int getSpawnHeight(LevelHeightAccessor level) { return 378; }

    private static final class Source {
        static final StormVolume VOLUME=StormAssets.load().join().design().volume();
        static final BlockState[] PALETTE=states(VOLUME);
    }

    static BlockState[] states(StormVolume volume) {
        var palette=volume.palette();
        var result=new BlockState[palette.size()];
        for (int i=0;i<result.length;i++) {
            var name=palette.get(i);
            try {
                var state=BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(),name,false).blockState();
                if (state.hasBlockEntity() || !state.getFluidState().isEmpty() || (i==0)!=state.isAir())
                    throw new IllegalArgumentException("Invalid baked material "+name);
                result[i]=state;
            } catch (CommandSyntaxException bad) {
                throw new IllegalArgumentException("Unknown baked material "+name,bad);
            }
        }
        return result;
    }

    @Override public CompletableFuture<ChunkAccess> fillFromNoise(Blender blender,RandomState random,
            StructureManager structures,ChunkAccess chunk) {
        if (chunk.getMinBuildHeight()!=StormColumn.LOW || chunk.getMaxBuildHeight()!=StormColumn.HIGH)
            throw new IllegalStateException("body_v1 requires its original 4064-block dimension");
        var pos=chunk.getPos();
        var source=new StormColumn(Source.VOLUME,pos.x,pos.z);
        write(source,chunk,Source.PALETTE);
        return CompletableFuture.completedFuture(chunk);
    }

    static void write(StormColumn source,ChunkAccess chunk,BlockState[] palette) {
        var sections=chunk.getSections();
        if (sections.length!=StormColumn.COUNT) throw new IllegalStateException("Wrong section count");
        if (source.blockCount()==0) return;
        for (int s=0;s<sections.length;s++) if (source.common(s)!=0 && !sections[s].hasOnlyAir())
            throw new IllegalStateException("Refusing to overwrite an existing body section");
        for (int s=0;s<sections.length;s++) {
            int state=source.common(s);
            if (state==0) continue;
            var section=sections[s];
            if (state>0) {
                var blocks=new PalettedContainer<>(Block.BLOCK_STATE_REGISTRY,palette[state],
                        PalettedContainer.Strategy.SECTION_STATES);
                sections[s]=new LevelChunkSection(blocks,section.getBiomes());
            } else {
                section.acquire();
                try {
                    for (int i=0;i<4096;i++) {
                        int material=source.get(s,i);
                        if (material!=0) section.setBlockState(i&15,i>>8,(i>>4)&15,palette[material],false);
                    }
                } finally { section.release(); }
            }
        }
        var ground=chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.OCEAN_FLOOR_WG);
        var surface=chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.WORLD_SURFACE_WG);
        for (int z=0;z<16;z++) for (int x=0;x<16;x++) {
            int y=source.firstFree(x,z)-1;
            if (y<StormColumn.LOW) continue;
            var state=sections[chunk.getSectionIndex(y)].getBlockState(x,y&15,z);
            ground.update(x,y,z,state);
            surface.update(x,y,z,state);
        }
    }

    @Override public int getBaseHeight(int x,int z,Heightmap.Types type,LevelHeightAccessor level,RandomState random) {
        int[] top={level.getMinBuildHeight()};
        var range=new StormVolume.Bounds(x,level.getMinBuildHeight(),z,x+1,level.getMaxBuildHeight(),z+1);
        Source.VOLUME.forEach(range,(a,b,c,u,v,w,state,group)->{
            if (v>top[0] && type.isOpaque().test(Source.PALETTE[state])) top[0]=v;
        });
        return top[0];
    }
    @Override public NoiseColumn getBaseColumn(int x,int z,LevelHeightAccessor level,RandomState random) {
        int low=level.getMinBuildHeight();
        var column=new BlockState[level.getHeight()];
        Arrays.fill(column,Blocks.AIR.defaultBlockState());
        Source.VOLUME.forEach(new StormVolume.Bounds(x,low,z,x+1,level.getMaxBuildHeight(),z+1),
                (a,b,c,u,v,w,state,group)->Arrays.fill(column,b-low,v-low,Source.PALETTE[state]));
        return new NoiseColumn(low,column);
    }
}
