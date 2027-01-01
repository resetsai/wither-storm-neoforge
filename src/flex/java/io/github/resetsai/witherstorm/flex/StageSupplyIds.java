package io.github.resetsai.witherstorm.flex;

import static io.github.resetsai.witherstorm.flex.GrowthRules.require;

import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** Every credited id remains spent, including after placement. Seal only already committed ids. */
final class StageSupplyIds {
    static final int PAGE=4096;
    private static final int PAGES=1024;
    private final UUID stage;
    private final ObjectOpenHashSet<UUID> spent=new ObjectOpenHashSet<>();
    private final ArrayList<UUID> pages=new ArrayList<>();
    private final long[] tail=new long[2*PAGE];
    private int used;

    StageSupplyIds(UUID stage) { this.stage=stage; }
    boolean contains(UUID id) { return spent.contains(id); }
    int size() { return spent.size(); }
    boolean full() { return size()==PAGE*PAGES; }

    private CompoundTag page(UUID id,long[] values) {
        var row=new CompoundTag();
        row.putUUID("Stage",stage);
        row.putUUID("Page",id);
        row.putInt("Index",pages.size());
        row.putLongArray("Ids",values);
        return row;
    }

    record Checkpoint(int pages,int used,long tail0,long tail1) {}

    Checkpoint checkpoint() {
        return new Checkpoint(pages.size(),used,tail[0],tail[1]);
    }

    void rollback(StageSupplyFile file,Checkpoint mark,UUID id) {
        spent.remove(id);
        if (pages.size()>mark.pages) {
            var sealed=pages.remove(pages.size()-1);
            tail[0]=mark.tail0;
            tail[1]=mark.tail1;
            used=tail.length;
            if (file!=null) file.unlinkSealed(sealed);
        } else {
            used=mark.used;
        }
    }

    void add(StageSupplyFile file,UUID id) {
        require(!full() && !contains(id),"整模凭据已入账或已满");
        if (used==tail.length) {
            var next=UUID.randomUUID();
            file.seal(next,page(next,tail));
            pages.add(next);
            used=0;
        }
        spent.add(id);
        tail[used++]=id.getMostSignificantBits();
        tail[used++]=id.getLeastSignificantBits();
    }

    CompoundTag save() {
        var tag=new CompoundTag();
        var index=new ListTag();
        for (var id : pages) {
            var row=new CompoundTag();
            row.putUUID("Page",id);
            index.add(row);
        }
        tag.put("Pages",index);
        tag.putLongArray("Tail",Arrays.copyOf(tail,used));
        return tag;
    }

    private void index(long[] values) {
        for (int i=0;i<values.length;i+=2)
            require(spent.add(new UUID(values[i],values[i+1])),"整模凭据重复");
    }

    void load(StageSupplyFile file,CompoundTag tag) {
        var rows=tag.getList("Pages",Tag.TAG_COMPOUND);
        require(rows.size()<PAGES,"整模凭据分页过多");
        for (int i=0;i<rows.size();i++) {
            var id=rows.getCompound(i).getUUID("Page");
            var row=file.page(id);
            var values=row.getLongArray("Ids");
            require(values.length==tail.length && row.equals(page(id,values)),"整模凭据分页归属不符");
            index(values);
            pages.add(id);
        }
        var values=tag.getLongArray("Tail");
        require(values.length<=tail.length && values.length%2==0,"整模凭据尾页不完整");
        index(values);
        System.arraycopy(values,0,tail,0,values.length);
        used=values.length;
    }
}
