package io.github.miniai_saka.eez;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ContourTest {
    @Test void croppedContoursMatchFullRasterWithoutInventingBorders() {
        int n=101,step=4;byte[] cells=new byte[n*n];
        for(int z=0;z<n;z++)for(int x=0;x<n;x++)cells[z*n+x]=(byte)(x<25+(z%17)?0:x<70?1:2);
        SeaGrid g=new SeaGrid(n,step,-200,-200,cells);g.prepareContours(12,100,150,true,64);
        int min=(n-1)/2-64/step,max=(n-1)/2+64/step+1;
        for(Layer layer:List.of(Layer.BASELINE,Layer.TERRITORIAL,Layer.EEZ,Layer.SHELF)) {
            boolean[] mask=new boolean[cells.length];
            for(int i=0;i<mask.length;i++)mask[i]=switch(layer) {
                case BASELINE -> cells[i]==0;
                case TERRITORIAL -> cells[i]==0||g.distance[i]<=12;
                case EEZ -> cells[i]==0||g.distance[i]<=100;
                default -> cells[i]==0||(cells[i]==1&&g.connectedShelf[i]&&g.distance[i]<=150);
            };
            assertEquals(Geometry.outline(mask,n,g.x0,g.z0,step,min,max),g.contours.get(layer));
        }
        assertSame(g.contours.get(Layer.TERRITORIAL),g.contours.get(Layer.AIRSPACE));
    }
    @Test void uniformOceanHasNoFalseRectangleAtCropBoundary() {
        byte[] ocean=new byte[101*101];Arrays.fill(ocean,(byte)1);
        SeaGrid g=new SeaGrid(101,4,-200,-200,ocean);g.prepareContours(12,200,350,true,64);
        assertTrue(g.contours.values().stream().allMatch(List::isEmpty));
    }
    @Test void clippingWorksAcrossNegativeWorldCoordinates() {
        assertEquals(new Geometry.Edge(-5,-3,5,-3),Geometry.clip(new Geometry.Edge(20,-3,-20,-3),-5,-5,5,5));
        assertEquals(new Geometry.Edge(-3,-5,-3,5),Geometry.clip(new Geometry.Edge(-3,20,-3,-20),-5,-5,5,5));
        assertNull(Geometry.clip(new Geometry.Edge(6,-20,6,20),-5,-5,5,5));
        assertNull(Geometry.clip(new Geometry.Edge(5,5,10,5),-5,-5,5,5));
    }
    @Test void smallestAndEvenRastersRemainInBounds() {
        for(int n:new int[]{3,4,20,21}) {
            SeaGrid g=new SeaGrid(n,4,0,0,new byte[n*n]);
            assertDoesNotThrow(()->g.prepareContours(12,200,350,false,256));
            assertTrue(g.contours.values().stream().allMatch(List::isEmpty));
        }
    }
}
