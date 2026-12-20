/*
 * Decompiled with CFR 0.152.
 */
package com.example.hadesrealm;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.PriorityQueue;

public final class LurkPath {
    private static final int[][] DIRS = new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
    private final Grid g;

    public LurkPath(Grid g) {
        this.g = g;
    }

    public boolean free(int x, int y, int z) {
        return !this.g.blocked(x, y, z) && !this.g.hazard(x, y, z);
    }

    public boolean standable(int x, int y, int z) {
        return this.g.floor(x, y - 1, z) && this.free(x, y, z) && this.free(x, y + 1, z);
    }

    private static long key(int x, int y, int z) {
        return (long)(x & 0x3FFFFFF) << 38 | (long)(z & 0x3FFFFFF) << 12 | (long)(y + 64 & 0xFFF);
    }

    public List<int[]> find(int sx, int sy, int sz, Goal goal, int maxNodes, double maxRadius) {
        List<int[]> p;
        PriorityQueue<Node> open = new PriorityQueue<Node>(Comparator.comparingDouble(n -> n.cost));
        HashMap<Long, Double> bestCost = new HashMap<Long, Double>();
        HashSet<Long> closed = new HashSet<Long>();
        Node start = new Node(sx, sy, sz, 0.0, null);
        open.add(start);
        bestCost.put(LurkPath.key(sx, sy, sz), 0.0);
        Node fallback = null;
        double fallbackScore = Double.NEGATIVE_INFINITY;
        int expanded = 0;
        double r2 = maxRadius * maxRadius;
        while (!open.isEmpty() && expanded < maxNodes) {
            Node n2 = open.poll();
            if (!closed.add(LurkPath.key(n2.x, n2.y, n2.z))) continue;
            ++expanded;
            if (n2 != start) {
                if (goal.reached(n2.x, n2.y, n2.z)) {
                    return LurkPath.build(n2);
                }
                double sc = goal.score(n2.x, n2.y, n2.z);
                if (sc > fallbackScore) {
                    fallbackScore = sc;
                    fallback = n2;
                }
            }
            for (int[] d : DIRS) {
                long k;
                boolean diag;
                int nx = n2.x + d[0];
                double ddx = nx - sx;
                int nz = n2.z + d[1];
                double ddz = nz - sz;
                if (ddx * ddx + ddz * ddz > r2) continue;
                boolean bl = diag = d[0] != 0 && d[1] != 0;
                if (diag && (!this.free(n2.x + d[0], n2.y, n2.z) || !this.free(n2.x + d[0], n2.y + 1, n2.z) || !this.free(n2.x, n2.y, n2.z + d[1]) || !this.free(n2.x, n2.y + 1, n2.z + d[1]))) continue;
                double step = diag ? 1.4142 : 1.0;
                int ny = Integer.MIN_VALUE;
                double extra = 0.0;
                if (this.standable(nx, n2.y, nz)) {
                    ny = n2.y;
                } else if (this.free(n2.x, n2.y + 2, n2.z) && this.standable(nx, n2.y + 1, nz)) {
                    ny = n2.y + 1;
                    extra = 0.5;
                } else if (this.free(nx, n2.y, nz) && this.free(nx, n2.y + 1, nz)) {
                    for (int drop = 1; drop <= 3 && this.free(nx, n2.y - drop, nz); ++drop) {
                        if (!this.standable(nx, n2.y - drop, nz)) continue;
                        ny = n2.y - drop;
                        extra = 0.3 * (double)drop;
                        break;
                    }
                }
                if (ny == Integer.MIN_VALUE || closed.contains(k = LurkPath.key(nx, ny, nz))) continue;
                double c = n2.cost + step + extra;
                Double old = (Double)bestCost.get(k);
                if (old != null && old <= c) continue;
                bestCost.put(k, c);
                open.add(new Node(nx, ny, nz, c, n2));
            }
        }
        if (fallback != null && (p = LurkPath.build(fallback)).size() >= 3) {
            return p;
        }
        return null;
    }

    private static List<int[]> build(Node n) {
        LinkedList<int[]> out = new LinkedList<int[]>();
        Node k = n;
        while (k != null) {
            out.addFirst(new int[]{k.x, k.y, k.z});
            k = k.prev;
        }
        return out;
    }

    public static interface Grid {
        public boolean blocked(int var1, int var2, int var3);

        public boolean hazard(int var1, int var2, int var3);

        public boolean floor(int var1, int var2, int var3);
    }

    private static final class Node {
        final int x;
        final int y;
        final int z;
        final double cost;
        final Node prev;

        Node(int x, int y, int z, double cost, Node prev) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.cost = cost;
            this.prev = prev;
        }
    }

    public static interface Goal {
        public boolean reached(int var1, int var2, int var3);

        public double score(int var1, int var2, int var3);
    }
}

