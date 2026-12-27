package carpet.logging.chunkExpiringMap;

import it.unimi.dsi.fastutil.HashCommon;

import java.util.ConcurrentModificationException;

public class ChunkMapLookup
{
	// fastutil 8.2.1 may replace the mask and arrays separately during rehash.
	// Probe only the captured key array, for at most one full turn.
	public static int find(long[] keys, boolean containsNullKey, long key)
	{
		int capacity = keys.length - 1;
		if (key == 0)
		{
			return containsNullKey ? capacity : -1;
		}

		int mask = capacity - 1;
		int pos = (int)HashCommon.mix(key) & mask;
		for (int i = 0; i < capacity; ++i)
		{
			long current = keys[pos];
			if (current == 0)
			{
				return -1;
			}
			if (current == key)
			{
				return pos;
			}
			pos = (pos + 1) & mask;
		}
		return -1;
	}

	public static <T> T peek(long[] keys, T[] values, boolean containsNullKey, long key)
	{
		if (keys.length != values.length)
		{
			throw new ConcurrentModificationException();
		}
		int pos = find(keys, containsNullKey, key);
		return pos < 0 ? null : values[pos];
	}
}
