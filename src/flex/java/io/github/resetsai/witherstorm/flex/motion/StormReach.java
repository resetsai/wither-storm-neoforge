package io.github.resetsai.witherstorm.flex.motion;

import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Necessary conditions on the full observation sphere, not an aim solution.
 * No chunks, living targets, ray tests or attack permissions are involved. */
public final class StormReach {
    private StormReach() {}
    static final double YAW=18, PITCH=12;
    private static final double CY=Math.cos(Math.toRadians(YAW)), SY=Math.sin(Math.toRadians(YAW));
    private static final double CP=Math.cos(Math.toRadians(PITCH)), SP=Math.sin(Math.toRadians(PITCH));

    public static boolean mouth(StormRig rig,int head,Vector3dc center,double radius) {
        var m=rig.head(head);
        double socket=m.eye().distance(m.pivot())+StormDischarge.DEPTH;
        return possible(m,head,center,radius,StormDischarge.RELEASE,StormDischarge.down(head),
                socket+StormDischarge.MIN,socket+StormDischarge.MAX);
    }

    public static boolean eye(StormRig rig,int head,Vector3dc center,double radius,double near,double far) {
        var m=rig.head(head);
        double socket=m.eye().distance(m.pivot())+2/m.forward().z();
        return possible(m,head,center,radius,StormAim.REFERENCE,0,socket+near,socket+far);
    }

    private static boolean possible(StormRig.Mount mount,int head,Vector3dc center,double radius,
                                    int tick,double down,double near,double far) {
        // The entity's centre is in the sphere but its proposed block centre
        // can lie half a cell diagonal farther out. Include the aim tolerance.
        double r=radius+Math.sqrt(.75)+.04;
        for (int hand=-1;hand<=1;hand+=2) {
            if (head!=1 && head-1!=hand) continue;
            var body=StormBody.steadyPull(tick,hand);
            var d=new Vector3d(center).sub(body.dx(),body.dy(),body.dz()).sub(mount.pivot());
            mount.basis().transformInverse(d);
            // The mouth sits off-axis. In the neck plane, every reachable
            // point satisfies y*cos(pitch) - planar*sin(pitch) = -down.
            // Each plane/distance bound is 1-Lipschitz, so even a target on
            // the observation sphere's rim can only close a gap of r.
            if (Math.abs(d.x)*CY-d.z*SY>r) continue;
            if (Math.abs(d.y*CP+down)-Math.hypot(d.x,d.z)*SP>r) continue;
            double length=d.length();
            if (length+r>=Math.hypot(near,down) && length-r<=Math.hypot(far,down)) return true;
        }
        return false;
    }
}
