package io.github.aindriub.dataprism.connectors.rest;

import java.util.List;

/**
 * The bounded pool of named marker types a configured source's object positions are keyed on.
 *
 * <p>Core's {@code FieldMetadataResolver} keys everything on a {@code Class}, so each distinct object
 * position in a source's path set takes one of these, in canonical path order, so a position's token does
 * not depend on the order the YAML lists its keys in. The classes are never instantiated and carry no
 * state; only their stable names and identities are used. A source needing more than {@link #SIZE} fails
 * at startup naming the count and this bound.
 */
final class ConfiguredJsonPathSlots {

    /** How many object positions one source may declare. */
    static final int SIZE = 64;

    static final List<Class<?>> POOL = List.of(
            Slot0.class,
            Slot1.class,
            Slot2.class,
            Slot3.class,
            Slot4.class,
            Slot5.class,
            Slot6.class,
            Slot7.class,
            Slot8.class,
            Slot9.class,
            Slot10.class,
            Slot11.class,
            Slot12.class,
            Slot13.class,
            Slot14.class,
            Slot15.class,
            Slot16.class,
            Slot17.class,
            Slot18.class,
            Slot19.class,
            Slot20.class,
            Slot21.class,
            Slot22.class,
            Slot23.class,
            Slot24.class,
            Slot25.class,
            Slot26.class,
            Slot27.class,
            Slot28.class,
            Slot29.class,
            Slot30.class,
            Slot31.class,
            Slot32.class,
            Slot33.class,
            Slot34.class,
            Slot35.class,
            Slot36.class,
            Slot37.class,
            Slot38.class,
            Slot39.class,
            Slot40.class,
            Slot41.class,
            Slot42.class,
            Slot43.class,
            Slot44.class,
            Slot45.class,
            Slot46.class,
            Slot47.class,
            Slot48.class,
            Slot49.class,
            Slot50.class,
            Slot51.class,
            Slot52.class,
            Slot53.class,
            Slot54.class,
            Slot55.class,
            Slot56.class,
            Slot57.class,
            Slot58.class,
            Slot59.class,
            Slot60.class,
            Slot61.class,
            Slot62.class,
            Slot63.class);

    private ConfiguredJsonPathSlots() {
    }

    private static final class Slot0 {
    }

    private static final class Slot1 {
    }

    private static final class Slot2 {
    }

    private static final class Slot3 {
    }

    private static final class Slot4 {
    }

    private static final class Slot5 {
    }

    private static final class Slot6 {
    }

    private static final class Slot7 {
    }

    private static final class Slot8 {
    }

    private static final class Slot9 {
    }

    private static final class Slot10 {
    }

    private static final class Slot11 {
    }

    private static final class Slot12 {
    }

    private static final class Slot13 {
    }

    private static final class Slot14 {
    }

    private static final class Slot15 {
    }

    private static final class Slot16 {
    }

    private static final class Slot17 {
    }

    private static final class Slot18 {
    }

    private static final class Slot19 {
    }

    private static final class Slot20 {
    }

    private static final class Slot21 {
    }

    private static final class Slot22 {
    }

    private static final class Slot23 {
    }

    private static final class Slot24 {
    }

    private static final class Slot25 {
    }

    private static final class Slot26 {
    }

    private static final class Slot27 {
    }

    private static final class Slot28 {
    }

    private static final class Slot29 {
    }

    private static final class Slot30 {
    }

    private static final class Slot31 {
    }

    private static final class Slot32 {
    }

    private static final class Slot33 {
    }

    private static final class Slot34 {
    }

    private static final class Slot35 {
    }

    private static final class Slot36 {
    }

    private static final class Slot37 {
    }

    private static final class Slot38 {
    }

    private static final class Slot39 {
    }

    private static final class Slot40 {
    }

    private static final class Slot41 {
    }

    private static final class Slot42 {
    }

    private static final class Slot43 {
    }

    private static final class Slot44 {
    }

    private static final class Slot45 {
    }

    private static final class Slot46 {
    }

    private static final class Slot47 {
    }

    private static final class Slot48 {
    }

    private static final class Slot49 {
    }

    private static final class Slot50 {
    }

    private static final class Slot51 {
    }

    private static final class Slot52 {
    }

    private static final class Slot53 {
    }

    private static final class Slot54 {
    }

    private static final class Slot55 {
    }

    private static final class Slot56 {
    }

    private static final class Slot57 {
    }

    private static final class Slot58 {
    }

    private static final class Slot59 {
    }

    private static final class Slot60 {
    }

    private static final class Slot61 {
    }

    private static final class Slot62 {
    }

    private static final class Slot63 {
    }
}
