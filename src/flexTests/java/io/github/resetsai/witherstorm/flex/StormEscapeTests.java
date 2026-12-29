package io.github.resetsai.witherstorm.flex;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class StormEscapeTests {
    private static final Vec3 AXIS=new Vec3(0,0,1);
    private static Vec3 at(double x) { return new Vec3(x,0,100); }

    private static StormEscape.Contact edge(double x) {
        return new StormEscape.Contact(at(x),AXIS,new Vec3(x,0,0),20,1,new Vec3(-.01,0,-.04));
    }

    private static StormEscape.History leaving() {
        var h=new StormEscape.History();
        h.touch(100,20,edge(15.3));
        h.touch(101,20,edge(15.7));
        return h;
    }

    @GameTest(template="joint")
    public static void crossingIsPhysicalAndExpires(GameTestHelper test) {
        var h=leaving();
        test.assertTrue(StormDraft.strength(.785,1)>StormDraft.MIN_FORCE
                && StormDraft.strength(.8075,1)<StormDraft.MIN_FORCE && StormDraft.strength(Double.NaN,1)==0,
                "History and impulse do not agree about the force boundary");
        test.assertTrue(h.passive(101) && h.bonus(101)==0 && !h.release(102,20,at(15.77)),
                "Mere movement inside the field created a reward");
        test.assertTrue(h.release(102,20,at(16.15)) && !h.release(102,20,at(16.15)),"Not exactly one crossing");
        test.assertTrue(h.bonus(101)==0 && h.bonus(102)==.24 && h.bonus(182)==.12 && h.bonus(261)>0
                && h.bonus(262)==0 && h.stale(262) && h.passive(165) && !h.passive(166),
                "Escape bonus or passive motion did not expire");
        test.succeed();
    }

    @GameTest(template="joint")
    public static void stoppedForceIsNotEscape(GameTestHelper test) {
        var h=leaving();
        test.assertTrue(!h.candidate(102,20,at(15.7)) && !h.candidate(102,20,at(15.7).add(0,0,1))
                && !h.candidate(102,20,at(15.1)) && !h.candidate(102,20,at(17.9))
                && !h.candidate(103,20,at(16.15)) && !h.candidate(102,21,at(16.15)),
                "Rotation, contraction, axial motion, teleport, lost tick or different order was credited");
        var one=new StormEscape.History();
        one.touch(101,20,edge(15.7));
        one.touch(101,20,edge(15.3));
        test.assertTrue(!one.candidate(102,20,at(16.15)),"Duplicate tick counted as continuous effort");
        var fall=new StormEscape.Contact(new Vec3(0,-15.7,100),AXIS,new Vec3(0,-15.7,0),20,1,Vec3.ZERO);
        test.assertTrue(!fall.outward(new Vec3(0,-16.5,100),true),"Falling through a field increased priority");
        var kick=new StormEscape.Contact(at(15.7),AXIS,new Vec3(15.7,0,0),20,1,new Vec3(.45,0,0));
        test.assertTrue(!kick.outward(at(16.15),true),"Self-applied velocity counted twice");
        var fade=new StormEscape.Contact(at(15.7),AXIS,new Vec3(15.7,0,0),20,.4,Vec3.ZERO);
        test.assertTrue(!fade.outward(at(16.15),false),"An already inactive edge was counted as a push");
        var changed=new StormEscape.History();
        changed.touch(100,15,edge(15.3));
        changed.touch(101,20,edge(15.7));
        test.assertTrue(!changed.candidate(102,20,at(16.15)),"Stitched together separate grants");
        test.succeed();
    }

    @GameTest(template="joint")
    public static void attentionDoesNotFollowReplacement(GameTestHelper test) {
        var book=new StormEscape();
        var actor=EntityType.PIG.create(test.getLevel());
        var replacement=EntityType.PIG.create(test.getLevel());
        replacement.setUUID(actor.getUUID());
        book.tick(200,e->true);
        book.touch(actor,200,100,edge(15.3));
        book.tick(201,e->true);
        book.touch(actor,201,100,edge(15.7));
        book.tick(202,e->true);
        var back=book.backtrack(actor,202,100,at(16.15));
        test.assertTrue(back!=null && back.distanceTo(new Vec3(-.45,0,0))<1.e-6
                && book.backtrack(replacement,202,100,at(16.15))==null,"History followed UUID");
        book.leave(actor,202,100,at(16.15),1);
        test.assertTrue(book.bonus(actor,202)>0 && book.bonus(replacement,202)==0,"Reward followed UUID");
        book.tick(203,e->false);
        test.assertTrue(book.bonus(actor,203)==0 && !book.passive(actor,203),"Disallowed actor retained influence");
        book.touch(actor,203,100,edge(15.3));
        book.tick(205,e->true);
        test.assertTrue(!book.passive(actor,205),"A discontinuous stage retained a pull");
        for (int i=0;i<StormEscape.LIMIT;i++)
            book.touch(EntityType.PIG.create(test.getLevel()),205,100,edge(15.3));
        book.touch(replacement,205,100,edge(15.3));
        test.assertTrue(!book.passive(replacement,205),"History exceeded its budget");
        book.clear();
        book.touch(replacement,205,100,edge(15.3));
        test.assertTrue(book.passive(replacement,205),"Clearing did not release the bounded store");
        test.succeed();
    }
}
