package com.example.hadesrealm;

import java.util.*;

/**
 * Tiny block-grid path finder for the lurkers (pure Java, no Bukkit, so it can be unit tested).
 * Uniform-cost search over standable cells: 8 directions, step up 1, drop up to 3, no corner cutting.
 * It stops at the first cell that satisfies the goal, so the returned path is the cheapest one.
 */
public final class LurkPath {
    public interface Grid {
        boolean blocked(int x, int y, int z); // solid collision: a body can't be here
        boolean hazard(int x, int y, int z);  // liquid, fire, cactus, cobweb...: never walk through
        boolean floor(int x, int y, int z);   // can stand on top of this block
    }

    public interface Goal {
        boolean reached(int x, int y, int z);
        /** Used when no cell satisfies the goal: the path to the highest-scoring cell is returned instead. */
        double score(int x, int y, int z);
    }

    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private static final class Node {
        final int x, y, z; final double cost; final Node prev;
        Node(int x, int y, int z, double cost, Node prev) { this.x = x; this.y = y; this.z = z; this.cost = cost; this.prev = prev; }
    }

    private final Grid g;

    public LurkPath(Grid g) { this.g = g; }

    public boolean free(int x, int y, int z) { return !g.blocked(x, y, z) && !g.hazard(x, y, z); }

    public boolean standable(int x, int y, int z) {
        return g.floor(x, y - 1, z) && free(x, y, z) && free(x, y + 1, z);
    }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (long) ((y + 64) & 0xFFF);
    }

    /** @return cells from the start to the goal (or to the best fallback cell), or null if there is nowhere to go. */
    public List<int[]> find(int sx, int sy, int sz, Goal goal, int maxNodes, double maxRadius) {
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble((Node n) -> n.cost));
        Map<Long, Double> bestCost = new HashMap<>();
        Set<Long> closed = new HashSet<>();
        Node start = new Node(sx, sy, sz, 0, null);
        open.add(start);
        bestCost.put(key(sx, sy, sz), 0.0);
        Node fallback = null; double fallbackScore = Double.NEGATIVE_INFINITY;
        int expanded = 0;
        double r2 = maxRadius * maxRadius;
        while (!open.isEmpty() && expanded < maxNodes) {
            Node n = open.poll();
            if (!closed.add(key(n.x, n.y, n.z))) continue;
            expanded++;
            if (n != start) {
                if (goal.reached(n.x, n.y, n.z)) return build(n);
                double sc = goal.score(n.x, n.y, n.z);
                if (sc > fallbackScore) { fallbackScore = sc; fallback = n; }
            }
            for (int[] d : DIRS) {
                int nx = n.x + d[0], nz = n.z + d[1];
                double ddx = nx - sx, ddz = nz - sz;
                if (ddx * ddx + ddz * ddz > r2) continue;
                boolean diag = d[0] != 0 && d[1] != 0;
                if (diag && !(free(n.x + d[0], n.y, n.z) && free(n.x + d[0], n.y + 1, n.z)
                        && free(n.x, n.y, n.z + d[1]) && free(n.x, n.y + 1, n.z + d[1]))) continue;
                double step = diag ? 1.4142 : 1.0;
                int ny = Integer.MIN_VALUE; double extra = 0;
                if (standable(nx, n.y, nz)) {
                    ny = n.y;
                } else if (free(n.x, n.y + 2, n.z) && standable(nx, n.y + 1, nz)) {
                    ny = n.y + 1; extra = 0.5;
                } else if (free(nx, n.y, nz) && free(nx, n.y + 1, nz)) {
                    for (int drop = 1; drop <= 3; drop++) {
                        if (!free(nx, n.y - drop, nz)) break;
                        if (standable(nx, n.y - drop, nz)) { ny = n.y - drop; extra = 0.3 * drop; break; }
                    }
                }
                if (ny == Integer.MIN_VALUE) continue;
                long k = key(nx, ny, nz);
                if (closed.contains(k)) continue;
                double c = n.cost + step + extra;
                Double old = bestCost.get(k);
                if (old != null && old <= c) continue;
                bestCost.put(k, c);
                open.add(new Node(nx, ny, nz, c, n));
            }
        }
        if (fallback != null) {
            List<int[]> p = build(fallback);
            if (p.size() >= 3) return p;
        }
        return null;
    }

    private static List<int[]> build(Node n) {
        LinkedList<int[]> out = new LinkedList<>();
        for (Node k = n; k != null; k = k.prev) out.addFirst(new int[]{k.x, k.y, k.z});
        return out;
    }
}
