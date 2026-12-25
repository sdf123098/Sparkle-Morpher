package com.micaftic.morpher.resource;

import com.micaftic.morpher.client.render.BuiltModel;
import com.micaftic.morpher.resource.bundle.GeometryBaker;
import com.micaftic.morpher.resource.models.GeometryDescription;
import com.micaftic.morpher.resource.pojo.RawYsmModel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GeometryBaker must not bake zero-area (geometrically degenerate) quads, which cannot rasterize.
 * zero_size flags are deliberately not used for whole-cube removal because flagged cubes can own
 * a few legitimate faces (e.g. the two cap planes of a hat or single-face sheet decals).
 */
class GeometryBakerDegenerateFaceTest {

    private static GeometryDescription context() {
        return new GeometryDescription("geometry.test", 64, 64, 4, 4, new double[]{0, 1, 0});
    }

    private static RawYsmModel.RawFace face(float x0, float y0, float z0, float x1, float y1, float z1,
                                            float x2, float y2, float z2, float x3, float y3, float z3) {
        RawYsmModel.RawFace f = new RawYsmModel.RawFace();
        f.normal = new float[]{0, 1, 0};
        f.positions = new float[][]{{x0, y0, z0}, {x1, y1, z1}, {x2, y2, z2}, {x3, y3, z3}};
        f.u = new float[]{0, 1, 1, 0};
        f.v = new float[]{0, 0, 1, 1};
        return f;
    }

    private static RawYsmModel.RawFace collapsedFace() {
        // all four points coincide: zero area
        return face(0.1f, 0.2f, 0.3f, 0.1f, 0.2f, 0.3f, 0.1f, 0.2f, 0.3f, 0.1f, 0.2f, 0.3f);
    }

    private static RawYsmModel.RawFace squareFace(float y) {
        // unit quad on XZ plane: area 1.0
        return face(0, y, 0, 0, y, 1, 1, y, 1, 1, y, 0);
    }

    private static RawYsmModel.RawGeometry geometry(RawYsmModel.RawBone... bones) {
        RawYsmModel.RawGeometry geo = new RawYsmModel.RawGeometry();
        geo.textureWidth = 64;
        geo.textureHeight = 64;
        for (RawYsmModel.RawBone bone : bones) geo.bones.add(bone);
        return geo;
    }

    private static RawYsmModel.RawBone bone(String name, RawYsmModel.RawCube... cubes) {
        RawYsmModel.RawBone b = new RawYsmModel.RawBone();
        b.name = name;
        b.parentName = "";
        for (RawYsmModel.RawCube c : cubes) b.cubes.add(c);
        return b;
    }

    private static RawYsmModel.RawCube cube(RawYsmModel.RawFace... faces) {
        RawYsmModel.RawCube c = new RawYsmModel.RawCube();
        for (RawYsmModel.RawFace f : faces) c.faces.add(f);
        return c;
    }

    private static RawYsmModel.RawCube hatCubeWithCaps() {
        // six faces: four zero-area sides + two real caps, like StrawHat cube[3] in 枫璃
        RawYsmModel.RawCube c = new RawYsmModel.RawCube();
        RawYsmModel.RawFace z = collapsedFace();
        c.faces.add(z); c.faces.add(collapsedFace()); c.faces.add(collapsedFace()); c.faces.add(collapsedFace());
        c.faces.add(squareFace(0.5f));
        c.faces.add(squareFace(0.6f));
        c.unkInt2 = 1; // zero_size Y flag seen on the real model; must NOT delete the cube wholesale
        return c;
    }

    @Test
    void zeroAreaQuadsArePrunedBeforeBaking() {
        RawYsmModel.RawGeometry geo = geometry(bone("root", cube(collapsedFace(), squareFace(0f), squareFace(0.5f))));
        BuiltModel model = GeometryBaker.buildMesh(geo, context(), 0, null, false);
        int quads = 0;
        for (BuiltModel.BakedBone b : model.bakedBones) for (BuiltModel.BakedCube c : b.cubes) quads += c.quads.size();
        assertEquals(2, quads, "only the two non-degenerate unit quads may be baked");
        assertEquals(3, model.optimizationStats.quadsBefore);
        assertEquals(2, model.optimizationStats.quadsAfter);
        assertEquals(1, model.optimizationStats.degenerateFaces);
    }

    @Test
    void flaggedCubeKeepsItsLegitimateCapFaces() {
        RawYsmModel.RawGeometry geo = geometry(bone("StrawHat", hatCubeWithCaps()));
        BuiltModel model = GeometryBaker.buildMesh(geo, context(), 0, null, false);
        assertEquals(4, model.optimizationStats.degenerateFaces, "four zero-area side faces are counted");
        assertEquals(2, model.optimizationStats.quadsAfter, "two real caps remain");
        int cubes = 0;
        BuiltModel.BakedBone only = model.bakedBones.get(0);
        for (BuiltModel.BakedCube c : only.cubes) {
            cubes++;
            assertEquals(2, c.quads.size());
        }
        assertEquals(1, cubes, "flagged cube itself stays because two real faces are left");
    }

    @Test
    void cubeWithOnlyDegenerateFacesIsDropped() {
        RawYsmModel.RawGeometry geo = geometry(bone("empty", cube(collapsedFace(), collapsedFace())));
        BuiltModel model = GeometryBaker.buildMesh(geo, context(), 0, null, false);
        int cubes = 0;
        for (BuiltModel.BakedBone b : model.bakedBones) cubes += b.cubes.size();
        assertEquals(0, cubes, "a cube with no surviving quads must not be added");
        assertEquals(2, model.optimizationStats.degenerateFaces);
        assertEquals(0, model.optimizationStats.quadsAfter);
    }

    @Test
    void smallButRealQuadsSurvive() {
        // 0.01 x 0.01 = 1e-4 area real micro quad (above 1e-9 threshold)
        RawYsmModel.RawFace micro = face(0, 0, 0, 0, 0, 0.01f, 0.01f, 0, 0.01f, 0.01f, 0, 0);
        BuiltModel model = GeometryBaker.buildMesh(geometry(bone("micro", cube(micro))), context(), 0, null, false);
        assertEquals(0, model.optimizationStats.degenerateFaces, "real small quad must survive");
        assertEquals(1, model.optimizationStats.quadsAfter);
        assertEquals(1, model.bakedBones.get(0).cubes.get(0).quads.size());
        assertFalse(Double.isNaN(micro.positions[0][0]));
        assertTrue(model.bakedBones.get(0).cubes.size() == 1);
    }
}
