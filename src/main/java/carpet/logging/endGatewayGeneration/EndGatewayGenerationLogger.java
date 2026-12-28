package carpet.logging.endGatewayGeneration;

import carpet.logging.AbstractLogger;
import carpet.logging.LoggerRegistry;
import carpet.utils.GameUtil;
import carpet.utils.Messenger;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.world.World;

public class EndGatewayGenerationLogger extends AbstractLogger
{
	public static final String NAME = "endGatewayGeneration";
	private static final EndGatewayGenerationLogger INSTANCE = new EndGatewayGenerationLogger();

	private EndGatewayGenerationLogger()
	{
		super(NAME);
	}

	public static EndGatewayGenerationLogger getInstance()
	{
		return INSTANCE;
	}

	public void onEndGatewayPlaced(World world, BlockPos pos)
	{
		if (!LoggerRegistry.__endGatewayGeneration)
		{
			return;
		}

		long gameTime = world.getGameTime();
		BlockPos gatewayPos = pos.toImmutable();
		GameUtil.ensureOnServerThread(() -> this.log(() -> new ITextComponent[]{
				Messenger.c("g [" + gameTime + "] ", "w End Gateway generated at ", Messenger.coord(gatewayPos, world.getDimension().getType()))
		}));
	}
}
