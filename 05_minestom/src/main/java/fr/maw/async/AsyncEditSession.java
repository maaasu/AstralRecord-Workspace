/* AstralRecord Dev2 向けに変更。来歴は META-INF/third-party/maw/SOURCE.txt を参照。 */
package fr.maw.async;

import fr.maw.history.BlockChange;
import fr.maw.history.ChangeSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minestom.server.instance.block.Block;

/** 設置・置換の計算結果を変更前後のブロック状態として記録する。 */
public final class AsyncEditSession {
    public static class MaxBlocksExceededException extends RuntimeException {
        public MaxBlocksExceededException(String message) {
            super(message);
        }
    }

    private final Block.Getter blockGetter;
    private final int maxBlocks;
    private final List<BlockChange> recordedChanges = new ArrayList<>();

    public AsyncEditSession(Block.Getter blockGetter, int maxBlocks) {
        this.blockGetter = Objects.requireNonNull(blockGetter, "blockGetter cannot be null");
        this.maxBlocks = maxBlocks > 0 ? maxBlocks : Integer.MAX_VALUE;
    }

    public Block getBlock(int x, int y, int z) {
        return blockGetter.getBlock(x, y, z);
    }

    public synchronized void setBlock(int x, int y, int z, Block newBlock) {
        if (recordedChanges.size() >= maxBlocks) {
            throw new MaxBlocksExceededException("Block limit of " + maxBlocks + " exceeded!");
        }
        Block previous = getBlock(x, y, z);
        if (previous == null) {
            previous = Block.AIR;
        }
        if (previous.equals(newBlock)) {
            return;
        }
        recordedChanges.add(new BlockChange(x, y, z, previous, newBlock));
    }

    public synchronized ChangeSet createChangeSet() {
        return new ChangeSet(recordedChanges);
    }
}
