package sh.aki.feathermap.core;

/**
 * One kind of block as the map draws it: a name, its state, a colour and a rough shape.
 *
 * @param name   block id, such as "minecraft:stone"
 * @param state  the parts of the block state that change its look, such as "facing=east,half=top"; empty if none.
 *               The browser picks the game's model from this.
 * @param rgb    colour as 0xRRGGBB, used when there are no textures
 * @param shape  {@link #BOX}, {@link #CLEAR}, {@link #LEAVES} or {@link #PLANT}
 * @param height height in sixteenths of a block (16 = full, 8 = slab, 2 = one snow layer, less for flowing water)
 * @param full   a solid full cube: hides the faces next to it and everything below it from above
 * @param wet    stands in water (seagrass, kelp, waterlogged stairs): the browser draws water around it
 */
public record Kind(String name, String state, int rgb, int shape, int height, boolean full, boolean wet) {

    /** A solid box that hides what is behind it. */
    public static final int BOX = 0;
    /** A box you can see through: water, glass, ice. */
    public static final int CLEAR = 1;
    /** Leaves: drawn as a box, but light and the view pass through gaps. */
    public static final int LEAVES = 2;
    /** Grass, flowers, torches and other small things: drawn as a small cross. */
    public static final int PLANT = 3;

    /** Solid ground that cannot be seen from outside: sent so the browser knows it is there, never drawn. */
    public static final Kind HIDDEN = new Kind("feathermap:hidden", 0, BOX, 16);

    public Kind {
        if (shape < BOX || shape > PLANT) throw new IllegalArgumentException("shape " + shape);
        if (height < 0 || height > 16) throw new IllegalArgumentException("height " + height);
    }

    /** A kind with no state; full when it is a box of full height. */
    public Kind(String name, int rgb, int shape, int height) {
        this(name, "", rgb, shape, height, shape == BOX && height == 16, false);
    }

    /** True when nothing below this block can be seen from above. */
    public boolean hidesBelow() {
        return full;
    }
}
