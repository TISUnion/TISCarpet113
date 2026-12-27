package carpet.logging.chunkExpiringMap;

import carpet.utils.Messenger;
import it.unimi.dsi.fastutil.longs.Long2LongMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import net.minecraft.util.ExpiringMap;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.chunk.ChunkStatus;

import javax.annotation.Nullable;
import java.util.ConcurrentModificationException;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.function.Function;

public class ExpiringMapStatistic
{
	private boolean unavailable;
	private int ready;
	private int blocked;
	private int locked;
	private int pinned;
	private long nextExpiry = Long.MAX_VALUE;
	private long unblockTime;
	private final Long2ObjectOpenHashMap<ChunkState> chunks;

	public ExpiringMapStatistic(long[] positions)
	{
		this.chunks = new Long2ObjectOpenHashMap<>(positions.length);
		for (long pos : positions)
		{
			this.chunks.put(pos, new ChunkState());
		}
	}

	public <T> void collect(ExpiringMap<T> map, long now, @Nullable Function<T, ChunkPrimer> getPrimer)
	{
		try
		{
			this.scan(map, now, getPrimer);
		}
		catch (ConcurrentModificationException | ArrayIndexOutOfBoundsException | NoSuchElementException e)
		{
			// A concurrent removal or rehash invalidated the iterator. Discard this sample.
			this.unavailable = true;
			for (ChunkState chunk : this.chunks.values())
			{
				chunk.state = State.UNKNOWN;
			}
		}
	}

	private <T> void scan(ExpiringMap<T> map, long now, @Nullable Function<T, ChunkPrimer> getPrimer)
	{
		int pending = this.chunks.size();
		boolean summary = pending == 0;
		int timedElements = 0;
		long barrier = 0;
		// Links can change under the iterator. Never follow more than the initial entry count.
		int count = map.getTimeCount$TISCM();
		ObjectIterator<Long2LongMap.Entry> iterator = map.getTimeIterator$TISCM();
		for (int i = 0; i < count; ++i)
		{
			Long2LongMap.Entry entry = iterator.next();
			long key = entry.getLongKey();
			// refreshTimes requires age > lifespan, including at the millisecond boundary.
			long remaining = entry.getLongValue() + map.getLifespan$TISCM() + 1L - now;
			// refreshTimes stops even on a missed get or a chunk we are not tracking.
			barrier = Math.max(barrier, remaining);

			ChunkState chunk = summary ? null : this.chunks.get(key);
			if (!summary && chunk == null)
			{
				continue;
			}
			T element = map.peek$TISCM(key);
			if (summary)
			{
				if (element == null)
				{
					continue;
				}
				++timedElements;
				if (remaining <= 0 || this.nextExpiry == Long.MAX_VALUE)
				{
					this.count(remaining, barrier, map.shouldExpire$TISCM(element));
				}
				continue;
			}

			if (chunk.state != State.ABSENT)
			{
				throw new ConcurrentModificationException();
			}
			if (element == null)
			{
				chunk.state = State.GHOST;
			}
			else
			{
				chunk.track(remaining, barrier, getPrimer == null ? null : getPrimer.apply(element));
			}
			// Later timestamps cannot delay any of the chunks already found.
			if (--pending == 0)
			{
				break;
			}
		}

		if (count != map.getTimeCount$TISCM() || ((summary || pending > 0) && iterator.hasNext()))
		{
			throw new ConcurrentModificationException();
		}
		if (summary)
		{
			this.pinned = Math.max(0, map.size() - timedElements);
			return;
		}
		if (pending == 0 || getPrimer == null)
		{
			return;
		}
		// computeIfAbsent can insert a scheduled chunk without recording a timestamp.
		for (Long2ObjectMap.Entry<ChunkState> entry : this.chunks.long2ObjectEntrySet())
		{
			ChunkState chunk = entry.getValue();
			if (chunk.state == State.ABSENT)
			{
				T element = map.peek$TISCM(entry.getLongKey());
				if (element != null)
				{
					chunk.state = State.PINNED;
					ChunkStatus status = getPrimer.apply(element).getStatus();
					chunk.detail = status == null ? "?" : status.getName();
				}
			}
		}
	}

	private void count(long remaining, long barrier, boolean canExpire)
	{
		// The first eligible element must wait for every timestamp up to and including its own.
		if (canExpire && this.nextExpiry == Long.MAX_VALUE)
		{
			this.nextExpiry = barrier;
		}
		if (remaining > 0)
		{
			return;
		}
		if (!canExpire)
		{
			++this.locked;
		}
		else if (barrier > 0)
		{
			++this.blocked;
			this.unblockTime = barrier;
		}
		else
		{
			++this.ready;
		}
	}

	private static String seconds(long millis)
	{
		return String.format(Locale.ROOT, "%4.1f", millis / 1000.0);
	}

	public ITextComponent summary(boolean protoChunk)
	{
		if (this.unavailable)
		{
			return Messenger.s("?", TextFormatting.GRAY);
		}
		String next = this.nextExpiry == Long.MAX_VALUE ? "-" : seconds(this.nextExpiry) + "s";
		ITextComponent result = this.ready > 0 ?
				Messenger.s("R" + this.ready, TextFormatting.GREEN) :
				Messenger.s(next, TextFormatting.WHITE);
		if (this.blocked > 0)
		{
			String unblock = seconds(this.unblockTime) + "s";
			String suffix = this.ready == 0 && unblock.equals(next) ? "" : "(" + unblock + ")";
			result.appendSibling(Messenger.s(" B" + this.blocked + suffix, TextFormatting.RED));
		}
		if (protoChunk && this.locked > 0)
		{
			result.appendSibling(Messenger.s(" L" + this.locked, TextFormatting.YELLOW));
		}
		if (protoChunk && this.pinned > 0)
		{
			result.appendSibling(Messenger.s(" P" + this.pinned, TextFormatting.AQUA));
		}
		return result;
	}

	ChunkState getChunk(long pos)
	{
		return this.chunks.get(pos);
	}

	enum State
	{
		UNKNOWN, ABSENT, GHOST, PINNED, ACTIVE, LOCKED, READY, BLOCKED
	}

	static class ChunkState
	{
		State state = State.ABSENT;
		private long time;
		private String detail;

		private void track(long remaining, long barrier, @Nullable ChunkPrimer primer)
		{
			if (primer != null)
			{
				boolean alive = primer.isAlive();
				boolean dirty = primer.isModified();
				if (alive || dirty)
				{
					this.detail = alive && dirty ? "Alive+Dirty" : (alive ? "Alive" : "Dirty");
				}
			}
			if (barrier > 0)
			{
				this.time = barrier;
				this.state = barrier > remaining ? State.BLOCKED : State.ACTIVE;
			}
			else
			{
				this.state = this.detail == null ? State.READY : State.LOCKED;
			}
		}

		boolean isWaiting()
		{
			return this.state == State.ACTIVE || this.state == State.BLOCKED;
		}

		ITextComponent format(boolean protoChunk)
		{
			switch (this.state)
			{
				case UNKNOWN:
					return Messenger.s("?", TextFormatting.GRAY);
				case GHOST:
					return Messenger.s(protoChunk ? "Ghost" : "-", TextFormatting.GRAY);
				case PINNED:
					return Messenger.s("Pinned(" + this.detail + ")", TextFormatting.AQUA);
				case ACTIVE:
				case BLOCKED:
					return Messenger.s(seconds(this.time) + "s" + (this.detail == null ? "" : "*"), this.state == State.BLOCKED ? TextFormatting.RED : TextFormatting.WHITE);
				case LOCKED:
					return Messenger.s(this.detail, TextFormatting.YELLOW);
				case READY:
					return protoChunk ? Messenger.s("Ready", TextFormatting.GREEN) : Messenger.s("Due", TextFormatting.DARK_GREEN);
				default:
					return Messenger.s("-", TextFormatting.GRAY);
			}
		}
	}
}
