package carpet.logging.chunkExpiringMap;

import carpet.logging.AbstractHUDLogger;
import carpet.logging.HUDLogger;
import carpet.utils.Messenger;
import carpet.utils.ReflectionUtil;
import com.mojang.datafixers.util.Pair;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.ExpiringMap;
import net.minecraft.util.Util;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.gen.AbstractChunkGenerator;
import net.minecraft.world.gen.ChunkCacheNeighborNotification;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.gen.IChunkGenerator;
import net.minecraft.world.gen.feature.Feature;
import net.minecraft.world.gen.feature.structure.Structure;
import net.minecraft.world.gen.feature.structure.StructureStart;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public class ChunkExpiringMapLogger extends AbstractHUDLogger
{
	public static final String NAME = "chunkExpiringMap";
	private static final int MAX_CHUNKS = 8;
	private static final ChunkExpiringMapLogger INSTANCE = new ChunkExpiringMapLogger();

	private ChunkExpiringMapLogger()
	{
		super(NAME);
	}

	public static ChunkExpiringMapLogger getInstance()
	{
		return INSTANCE;
	}

	@Override
	public String getDefaultLoggingOption()
	{
		return "endcity";
	}

	@Override
	public String[] getSuggestedLoggingOption()
	{
		return Feature.STRUCTURES.keySet().stream().sorted().toArray(String[]::new);
	}

	@Override
	public HUDLogger createCarpetLogger()
	{
		HUDLogger logger = super.createCarpetLogger();
		logger.addSubscriptionValidator((player, option) -> this.parseOption(option) != null);
		return logger;
	}

	private static class Option
	{
		final Structure<?> structure;
		final long[] positions;

		Option(Structure<?> structure, long[] positions)
		{
			this.structure = structure;
			this.positions = positions;
		}
	}

	@Nullable
	private Option parseOption(@Nullable String option)
	{
		String[] args = (option == null ? this.getDefaultLoggingOption() : option.trim()).split("\\s+");
		boolean hasStructure = !args[0].contains(",");
		String name = hasStructure ? args[0].toLowerCase(Locale.ROOT) : this.getDefaultLoggingOption();
		Structure<?> structure = Feature.STRUCTURES.get(name);
		int offset = hasStructure ? 1 : 0;
		if (structure == null || args.length - offset > MAX_CHUNKS)
		{
			return null;
		}

		long[] positions = new long[args.length - offset];
		try
		{
			for (int i = 0; i < positions.length; ++i)
			{
				String[] pair = args[i + offset].split(",", -1);
				if (pair.length != 2)
				{
					return null;
				}
				positions[i] = ChunkPos.asLong(Integer.parseInt(pair[0]), Integer.parseInt(pair[1]));
			}
		}
		catch (NumberFormatException e)
		{
			return null;
		}
		return new Option(structure, positions);
	}

	public void updateHud()
	{
		Map<Pair<World, String>, ITextComponent[]> messages = new HashMap<>();
		this.log((option, player) -> messages.computeIfAbsent(
						Pair.of(player.getEntityWorld(), option),
				key -> this.onHudUpdate(option, player)
		));
	}

	@Override
	public ITextComponent[] onHudUpdate(String option, EntityPlayer playerEntity)
	{
		Option parsed = this.parseOption(option);
		if (parsed == null)
		{
			return null;
		}

		ChunkProviderServer provider = ((WorldServer)playerEntity.getEntityWorld()).getChunkProvider();
		long now = Util.milliTime();
		ExpiringMapStatistic pc = new ExpiringMapStatistic(parsed.positions);
		ExpiringMapStatistic ss = new ExpiringMapStatistic(parsed.positions);
		pc.collect(provider.getChunkScheduler$TISCM().getScheduledChunkMap$TISCM(), now, wrapper -> wrapper.getResult());
		this.collectStructureStarts(provider.getChunkGenerator(), parsed.structure, ss, now);

		if (parsed.positions.length == 0)
		{
			return new ITextComponent[]{Messenger.c("g PC ", pc.summary(true), "g  | SS ", ss.summary(false))};
		}

		// Bypass Long2ObjectMaps.SynchronizedMap for the loaded flag as well.
		Object loadedChunks = ReflectionUtil.getField(provider.getLoadedChunks$TISCM(), "map").orElse(null);
		ITextComponent[] lines = new ITextComponent[parsed.positions.length];
		for (int i = 0; i < parsed.positions.length; ++i)
		{
			long pos = parsed.positions[i];
			String loaded = "g ?";
			if (loadedChunks instanceof ChunkCacheNeighborNotification)
			{
				loaded = ((ChunkCacheNeighborNotification)loadedChunks).containsChunk$TISCM(pos) ? "l L" : "g -";
			}
			ExpiringMapStatistic.ChunkState protoChunk = pc.getChunk(pos);
			ExpiringMapStatistic.ChunkState structStart = ss.getChunk(pos);
			boolean highlight = protoChunk.state == ExpiringMapStatistic.State.READY && structStart.isWaiting();
			lines[i] = Messenger.c(
					Messenger.s("[" + ChunkPos.getX(pos) + "," + ChunkPos.getZ(pos) + "] ", highlight ? TextFormatting.GOLD : TextFormatting.WHITE),
					loaded,
					"g  PC ", protoChunk.format(true), "g  | SS ", structStart.format(false)
			);
		}
		return lines;
	}

	private void collectStructureStarts(IChunkGenerator<?> generator, Structure<?> structure, ExpiringMapStatistic ss, long now)
	{
		if (!(generator instanceof AbstractChunkGenerator))
		{
			return;
		}
		Long2ObjectMap<StructureStart> cache = ((AbstractChunkGenerator<?>)generator).getStructureStartCache$TISCM(structure);
		if (cache != null)
		{
			// Long2ObjectMaps.SynchronizedMap
			Object map = ReflectionUtil.getField(cache, "map").orElse(null);
			if (map instanceof ExpiringMap)
			{
				ss.collect((ExpiringMap<?>)map, now, null);
			}
		}
	}
}
