import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;
import java.util.Random;
class Skin {
    public static void main(String[] args) throws Exception {
        var img=new BufferedImage(128,16,BufferedImage.TYPE_INT_RGB);
        var rng=new Random(193);
        int[] stone={0x161323,0x211c31,0x2d2643,0x3e3455,0x50456a,0x695a82,0x89749c};
        int[] vein={0x150f24,0x301b4a,0x502378,0x8138c3,0xc461ff,0xf6a0ff,0xffebfe};
        int[] cut={0x350c2f,0x621645,0x9e235f,0xd73175,0xf65380,0xff9a94,0xffdeb3};
        for(int k=0;k<8;k++)for(int y=0;y<16;y++)for(int x=0;x<16;x++){
            int u=Math.min(x,15-x),v=Math.min(y,15-y),d=Math.min(u,v);
            int noise=rng.nextInt(8);
            int rock=(int)Math.floorMod((x/3)*8441L+(y/3)*71L+k*13L,3);
            int a=1+rock+(noise<2?1:0)+(k==1?1:0);
            if(d==0)a=y==0||x==0?3:0;
            if(d==1&&y<9&&x<14)a+=1;
            int c=stone[a];
            int crack=(int)(7+2*Math.sin(y*.6)+.5*Math.sin(y*3));
            if(k==3&&x==crack&&y<10)c=vein[y<6?3:2];
            if(k==4&&Math.abs(x-crack)<4)c=vein[4-Math.abs(x-crack)+(noise<2?1:0)];
            if(k==5){
                int r=d-((u==v||u+v<6)?1:0);
                c=vein[r<0?0:new int[]{0,2,3,5,4,1,1,5}[r]];
                if(u==7&&v==7)c=vein[6];
            }
            if(k==6)c=vein[Math.min(6,1+d/2+rock)];
            if(k==7)c=cut[Math.min(6,d/2+rock+(noise<2?1:0))];
            img.setRGB(k*16+x,y,c);
        }
        ImageIO.write(img,"png",new File(args[0]));
    }
}
