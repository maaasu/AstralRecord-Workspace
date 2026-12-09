package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.ArrayList;
import java.util.List;
import net.minestom.server.coordinate.Vec;

/** Builds visual instructions from the immutable attack geometry, not from moved targets. */
public final class SeleneaWarningLayout {
    private static final double SURFACE_OFFSET = .08;
    private static final int CAP = 16;

    private SeleneaWarningLayout() {}

    public static List<Marker> build(SeleneaEncounter.Warning warning, Vec bodyCenter) {
        var area = warning.area();
        var markers = new ArrayList<Marker>();
        switch (area.shape()) {
            case MARKS -> {
                double maxDistance = area.radius() - 5;
                for (Vec mark : area.marks()) {
                    boolean clipped = maxDistance < 0 || radialSquared(mark,area.center()) > maxDistance * maxDistance;
                    markers.add(clipped ? circle(Style.GRIMOIRE,mark,1.2,3) : circle(Style.CIRCLE,mark,5,1.5));
                }
            }
            case INNER -> markers.add(circle(Style.CIRCLE,area.center(),12,1.5));
            case OUTER -> markers.add(circle(Style.BOUNDARY,area.center(),12,1.6));
            case RETURN -> markers.add(circle(Style.BOUNDARY,area.center(),area.radius(),1.6));
            case FORK -> {
                for (int ray=-1;ray<=1;ray++) {
                    double angle=ray*Math.PI/6, c=Math.cos(angle), s=Math.sin(angle);
                    Vec aim=new Vec(area.direction().x()*c+area.direction().z()*s,0,
                            area.direction().z()*c-area.direction().x()*s);
                    markers.add(segment(Style.LINE,area.center().sub(aim.mul(.5)),
                            area.center().add(aim.mul(area.radius()-.2)),2.5,1.4));
                }
            }
            case PASSAGE,ULTIMATE_PASSAGE -> {
                Vec aim = area.direction();
                Vec side = new Vec(-aim.z(),0,aim.x());
                double across = (area.shape() == SeleneaAttackArea.Shape.ULTIMATE_PASSAGE
                        ? SeleneaAttackArea.ULTIMATE_PASSAGE_HALF_WIDTH : 6) + .2;
                if (area.radius() > across) {
                    double extent = Math.max(0,Math.sqrt(area.radius()*area.radius() - across*across) - .2);
                    for(int sign : new int[]{-1,1}) {
                        Vec middle=area.center().add(side.mul(sign*across));
                        markers.add(segment(Style.EDGE,middle.sub(aim.mul(extent)),middle.add(aim.mul(extent)),.3,1.4));
                    }
                }
            }
            case NONE -> {
                switch(warning.move()) {
                    case INTRO, SEALS, EXPOSURE, INTERLUDE -> markers.add(circle(Style.GRIMOIRE,bodyCenter,1.8,3.5));
                    default -> { }
                }
            }
        }
        if (warning.move()==SeleneaCadence.Move.ULTIMATE || warning.move()==SeleneaCadence.Move.ECLIPSE) {
            double span=area.field()?16:10;
            markers.add(new Marker(Style.ECLIPSE,area.center().add(0,area.field()?14:7,0),0,span,1,span));
        }
        if (warning.move()==SeleneaCadence.Move.SEALS || warning.move()==SeleneaCadence.Move.BLINK) {
            for (Vec anchor : warning.hints()) {
                markers.add(circle(Style.SAFE,anchor,warning.move()==SeleneaCadence.Move.SEALS?3:1.5,1.6));
            }
        }
        return List.copyOf(markers.subList(0,Math.min(CAP,markers.size())));
    }

    private static Marker circle(Style style, Vec center, double radius, double height) {
        return new Marker(style,center.add(0,SURFACE_OFFSET,0),0,2*radius,height,2*radius);
    }

    private static Marker segment(Style style, Vec first, Vec last, double width, double height) {
        Vec delta=last.sub(first);
        double yaw=Math.toDegrees(Math.atan2(-delta.x(),delta.z()));
        return new Marker(style,first.add(delta.mul(.5)).add(0,SURFACE_OFFSET,0),yaw,width,height,delta.length());
    }

    private static double radialSquared(Vec a, Vec b) {
        double x=a.x()-b.x(), z=a.z()-b.z();
        return x*x+z*z;
    }

    public enum Style {
        CIRCLE(0,"warning_circle"), LINE(1,"warning_line"), BOUNDARY(2,"warning_boundary"), SAFE(3,"warning_safe"),
        EDGE(8,"warning_edge"), GRIMOIRE(9,"warning_grimoire"), ECLIPSE(12,"eclipse");
        public final int bedrock;
        public final String model;
        Style(int bedrock, String model) { this.bedrock=bedrock; this.model="selenea_"+model; }
    }
    public record Marker(Style style, Vec center, double yaw, double width, double height, double length) {}
}
