package io.github.miniai_saka.eez.client;

import com.mojang.blaze3d.systems.RenderSystem;
import io.github.miniai_saka.eez.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.*;
import net.fabricmc.fabric.api.client.rendering.v1.*;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.VertexBuffer;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.*;
import net.minecraft.client.util.InputUtil;
import net.minecraft.util.*;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;
import java.util.*;

public final class BoundaryClient implements ClientModInitializer {
    public static ClientPreferences preferences;
    public static List<JapanEez.Span> spans=List.of();
    public static String status="サーバーの調査結果を待っています…",dimension="";
    public static int progress,bottom=-64,top=320,airTop=320;
    public static int territorialDistance=12,eezDistance=200,extendedDistance=350;
    public static boolean extendedShelf=true,through=true;
    public static int[] colors=new int[Layer.values().length];
    private static final BufferBuilder meshBuilder=new BufferBuilder(262144);
    private static VertexBuffer mesh;
    private static boolean meshDirty=true,hasVertices;
    private static double originX,originZ;
    private static KeyBinding key;
    // Shared wall endpoints need only one vertical line per color and height range.
    private record Vertical(double x,double z,double low,double high,int color) {}
    @Override public void onInitializeClient() {
        preferences=ClientPreferences.load();
        Config defaults=new Config();for(Layer l:Layer.values())colors[l.ordinal()]=defaults.colors.get(l.key);
        key=KeyBindingHelper.registerKeyBinding(new KeyBinding("key.japan_eez.settings",InputUtil.Type.KEYSYM,GLFW.GLFW_KEY_B,"category.japan_eez"));
        UseItemCallback.EVENT.register((player,world,hand)->{if(world.isClient&&player.getStackInHand(hand).isOf(JapanEez.TOOL)){openSettings();return TypedActionResult.success(player.getStackInHand(hand));}return TypedActionResult.pass(player.getStackInHand(hand));});
        ClientTickEvents.END_CLIENT_TICK.register(client->{while(key.wasPressed())if(holding())openSettings();});
        ClientPlayConnectionEvents.JOIN.register((handler,sender,client)->client.execute(BoundaryClient::preferencesChanged));
        ClientPlayConnectionEvents.DISCONNECT.register((handler,client)->{
            spans=List.of();dimension="";status="サーバーの調査結果を待っています…";progress=0;
            if(mesh!=null){mesh.close();mesh=null;}meshDirty=true;hasVertices=false;
        });
        ClientPlayNetworking.registerGlobalReceiver(JapanEez.SNAPSHOT,(client,handler,buf,sender)->{
            String dim=buf.readString(256),text=buf.readString(1024);int pct=buf.readInt(),lo=buf.readInt(),hi=buf.readInt(),air=buf.readInt();boolean xray=buf.readBoolean();
            int td=buf.readInt(),ed=buf.readInt(),xd=buf.readInt();boolean xs=buf.readBoolean();int[] rgb=new int[Layer.values().length];for(int i=0;i<rgb.length;i++)rgb[i]=buf.readInt();
            int count=buf.readInt();if(count< -1||count>8192)return;
            List<JapanEez.Span> list=count<0?null:new ArrayList<>(count);
            Layer[] layers=Layer.values();
            for(int i=0;i<count;i++){
                int layer=buf.readUnsignedByte();double x1=buf.readDouble(),z1=buf.readDouble(),x2=buf.readDouble(),z2=buf.readDouble(),low=buf.readDouble(),high=buf.readDouble();boolean box=buf.readBoolean();
                if(layer>=layers.length||!Double.isFinite(x1+z1+x2+z2+low+high))return;
                list.add(new JapanEez.Span(layers[layer],x1,z1,x2,z2,low,high,box));
            }
            List<JapanEez.Span> updated=list==null?null:List.copyOf(list);
            client.execute(()->{
                if(updated!=null){spans=updated;meshDirty=true;}
                if(!Arrays.equals(colors,rgb)||airTop!=air||!dimension.equals(dim))meshDirty=true;
                dimension=dim;status=text;progress=pct;bottom=lo;top=hi;airTop=air;through=xray;
                territorialDistance=td;eezDistance=ed;extendedDistance=xd;extendedShelf=xs;colors=rgb;
            });
        });
        WorldRenderEvents.LAST.register(BoundaryClient::render);
        HudRenderCallback.EVENT.register((draw,delta)->{
            MinecraftClient c=MinecraftClient.getInstance();if(!holding()||!preferences.hud||c.options.hudHidden)return;
            String text="[境界] "+status+(progress<100?"  調査 "+progress+"%":"");
            int max=c.getWindow().getScaledWidth()-16;String shown=c.textRenderer.trimToWidth(text,max);
            draw.fill(5,5,Math.min(max+5,c.textRenderer.getWidth(shown)+12),36,0xA0101828);
            draw.drawTextWithShadow(c.textRenderer,shown,9,9,0xFFFFFF);
            draw.drawTextWithShadow(c.textRenderer,"右クリック / B: 表示設定  |  描画 "+spans.size()+"線分",9,23,0xB8D9EF);
        });
    }
    public static boolean holding(){var p=MinecraftClient.getInstance().player;return p!=null&&(p.getMainHandStack().isOf(JapanEez.TOOL)||p.getOffHandStack().isOf(JapanEez.TOOL));}
    public static void openSettings(){MinecraftClient c=MinecraftClient.getInstance();c.execute(()->c.setScreen(new BoundaryScreen(c.currentScreen)));}
    public static void preferencesChanged(){
        meshDirty=true;
        if(MinecraftClient.getInstance().getNetworkHandler()==null||!ClientPlayNetworking.canSend(JapanEez.PREFERENCES))return;
        int mask=0;for(Layer layer:Layer.values())if(preferences.enabled(layer))mask|=1<<layer.ordinal();
        var packet=PacketByteBufs.create();packet.writeInt(mask);ClientPlayNetworking.send(JapanEez.PREFERENCES,packet);
    }
    private static void vertex(double x,double y,double z,int rgb){
        meshBuilder.vertex(x-originX,y,z-originZ).color(rgb>>16&255,rgb>>8&255,rgb&255,217).next();hasVertices=true;
    }
    private static void line(double x1,double y1,double z1,double x2,double y2,double z2,int rgb){vertex(x1,y1,z1,rgb);vertex(x2,y2,z2,rgb);}
    private static void vertical(Set<Vertical> seen,double x,double z,double lo,double hi,int rgb){
        if(hi>lo&&seen.add(new Vertical(x,z,lo,hi,rgb)))line(x,lo,z,x,hi,z,rgb);
    }
    private static void rebuildMesh(){
        meshDirty=false;hasVertices=false;
        if(mesh!=null){mesh.close();mesh=null;}
        if(spans.isEmpty())return;
        originX=Math.floor(spans.get(0).x1()/16)*16;originZ=Math.floor(spans.get(0).z1()/16)*16;
        Set<Vertical> verticals=new HashSet<>();
        meshBuilder.begin(VertexFormat.DrawMode.DEBUG_LINES,VertexFormats.POSITION_COLOR);
        for(JapanEez.Span t:spans){
            if(!preferences.enabled(t.layer()))continue;
            double lo=t.low(),hi=t.high();
            if(preferences.customHeight){lo=Math.max(lo,preferences.bottomY);hi=Math.min(hi,preferences.topY);}
            if(t.layer()==Layer.AIRSPACE)hi=Math.min(hi,airTop);if(hi<lo)continue;
            int rgb=colors[t.layer().ordinal()];double x1=t.x1(),z1=t.z1(),x2=t.x2(),z2=t.z2();
            if(!t.box()){
                line(x1,lo,z1,x2,lo,z2,rgb);if(hi>lo)line(x1,hi,z1,x2,hi,z2,rgb);
            } else {
                for(double y:hi>lo?new double[]{lo,hi}:new double[]{lo}){
                    line(x1,y,z1,x1,y,z2,rgb);line(x1,y,z2,x2,y,z2,rgb);
                    line(x2,y,z2,x2,y,z1,rgb);line(x2,y,z1,x1,y,z1,rgb);
                }
                vertical(verticals,x1,z2,lo,hi,rgb);vertical(verticals,x2,z1,lo,hi,rgb);
            }
            vertical(verticals,x1,z1,lo,hi,rgb);vertical(verticals,x2,z2,lo,hi,rgb);
        }
        var built=meshBuilder.end();
        if(hasVertices){mesh=new VertexBuffer(VertexBuffer.Usage.STATIC);mesh.bind();mesh.upload(built);VertexBuffer.unbind();}
        else built.release();
    }
    private static void render(WorldRenderContext context){
        MinecraftClient c=MinecraftClient.getInstance();
        if(!holding()||c.world==null||c.options.hudHidden||spans.isEmpty()||!dimension.equals(c.world.getRegistryKey().getValue().toString()))return;
        if(meshDirty)rebuildMesh();if(!hasVertices||mesh==null)return;
        var matrices=context.matrixStack();matrices.push();Vec3d cam=context.camera().getPos();
        matrices.translate(originX-cam.x,-cam.y,originZ-cam.z);
        RenderSystem.enableBlend();RenderSystem.defaultBlendFunc();RenderSystem.disableCull();
        if(through)RenderSystem.disableDepthTest();RenderSystem.depthMask(false);
        try {
            mesh.bind();mesh.draw(matrices.peek().getPositionMatrix(),context.projectionMatrix(),GameRenderer.getPositionColorProgram());
        } finally {
            VertexBuffer.unbind();RenderSystem.depthMask(true);RenderSystem.enableDepthTest();RenderSystem.enableCull();RenderSystem.disableBlend();matrices.pop();
        }
    }
}
