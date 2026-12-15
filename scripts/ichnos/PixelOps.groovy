@groovy.transform.CompileStatic
class ICHNOSPixelOps {

    // Values of v where the mask byte is non-zero
    static float[] selectMasked(float[] v, byte[] m) {
        int c = 0;
        for (int k = 0; k < m.length; k++) if (m[k] != 0) c++;
        float[] out = new float[c];
        int j = 0;
        for (int k = 0; k < m.length; k++) if (m[k] != 0) { out[j] = v[k]; j++; }
        return out;
    }

    // Percentiles (0-100) of all values in several arrays together (NaN if there are none)
    static double[] percentilesOf(List<float[]> parts, double[] ps) {
        int total = 0;
        for (float[] p : parts) total += p.length;
        float[] all = new float[total];
        int o = 0;
        for (float[] p : parts) { System.arraycopy(p, 0, all, o, p.length); o += p.length; }
        java.util.Arrays.sort(all);
        double[] out = new double[ps.length];
        for (int i = 0; i < ps.length; i++)
            out[i] = total == 0 ? Double.NaN : (double) all[(int) Math.min(total - 1, Math.floor(ps[i] / 100.0d * total))];
        return out;
    }

    // One percentile (fraction 0-1) of an array
    static double percentile(float[] v, double p) {
        if (v.length == 0) return Double.NaN;
        float[] c = v.clone();
        java.util.Arrays.sort(c);
        return (double) c[(int) Math.min(c.length - 1, Math.floor(p * c.length))];
    }

    // Keep the low 24 bits (the label painted as an RGB colour), in place.
    static int[] lowBits(int[] d) {
        for (int k = 0; k < d.length; k++) d[k] = d[k] & 0xFFFFFF;
        return d;
    }

    // Non-zero pixels of a painted image as a boolean mask.
    static boolean[] toMask(int[] d) {
        boolean[] m = new boolean[d.length];
        for (int k = 0; k < d.length; k++) m[k] = (d[k] & 0xFFFFFF) != 0;
        return m;
    }

    // Grow every nucleus label outwards by up to dPx pixels into unlabelled pixels; each pixel goes
    // to the NEAREST nucleus (Voronoi split), so soma regions never overlap. Distances use the
    // 3-4 chamfer metric, which approximates Euclidean distance within ~6% (no square/diagonal bias).
    static int[] expandLabels(int[] lab, int w, int h, int dPx) {
        int inf = 1 << 29;
        int[] out = lab.clone();
        int[] d = new int[lab.length];
        for (int k = 0; k < lab.length; k++) d[k] = lab[k] > 0 ? 0 : inf;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int k = y * w + x;
                if (x > 0 && d[k - 1] + 3 < d[k]) { d[k] = d[k - 1] + 3; out[k] = out[k - 1]; }
                if (y > 0) {
                    int u = k - w;
                    if (d[u] + 3 < d[k]) { d[k] = d[u] + 3; out[k] = out[u]; }
                    if (x > 0 && d[u - 1] + 4 < d[k]) { d[k] = d[u - 1] + 4; out[k] = out[u - 1]; }
                    if (x < w - 1 && d[u + 1] + 4 < d[k]) { d[k] = d[u + 1] + 4; out[k] = out[u + 1]; }
                }
            }
        }
        for (int y = h - 1; y >= 0; y--) {
            for (int x = w - 1; x >= 0; x--) {
                int k = y * w + x;
                if (x < w - 1 && d[k + 1] + 3 < d[k]) { d[k] = d[k + 1] + 3; out[k] = out[k + 1]; }
                if (y < h - 1) {
                    int u = k + w;
                    if (d[u] + 3 < d[k]) { d[k] = d[u] + 3; out[k] = out[u]; }
                    if (x < w - 1 && d[u + 1] + 4 < d[k]) { d[k] = d[u + 1] + 4; out[k] = out[u + 1]; }
                    if (x > 0 && d[u - 1] + 4 < d[k]) { d[k] = d[u - 1] + 4; out[k] = out[u - 1]; }
                }
            }
        }
        int lim = 3 * dPx;
        for (int k = 0; k < lab.length; k++) if (lab[k] == 0 && d[k] > lim) out[k] = 0;
        return out;
    }

    // Per-label pixel lists. out[0] = start offsets (n+1), out[1] = pixel indices.
    static int[][] pixelLists(int[] lab, int n) {
        int[] count = new int[n + 1];
        for (int k = 0; k < lab.length; k++) {
            int l = lab[k];
            if (l > 0 && l <= n) count[l - 1]++;
        }
        int[] start = new int[n + 1];
        for (int i = 0; i < n; i++) start[i + 1] = start[i] + count[i];
        int[] fill = new int[n];
        int[] pix = new int[start[n]];
        for (int k = 0; k < lab.length; k++) {
            int l = lab[k];
            if (l > 0 && l <= n) {
                pix[start[l - 1] + fill[l - 1]] = k;
                fill[l - 1]++;
            }
        }
        int[][] out = new int[2][];
        out[0] = start;
        out[1] = pix;
        return out;
    }

    // Bounding boxes per label: out[0]=minX, out[1]=maxX, out[2]=minY, out[3]=maxY (-1 if empty)
    static int[][] bboxes(int[] lab, int w, int h, int n) {
        int[][] bb = new int[4][n];
        for (int i = 0; i < n; i++) { bb[0][i] = Integer.MAX_VALUE; bb[1][i] = -1; bb[2][i] = Integer.MAX_VALUE; bb[3][i] = -1; }
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int l = lab[row + x];
                if (l > 0 && l <= n) {
                    int i = l - 1;
                    if (x < bb[0][i]) bb[0][i] = x;
                    if (x > bb[1][i]) bb[1][i] = x;
                    if (y < bb[2][i]) bb[2][i] = y;
                    if (y > bb[3][i]) bb[3][i] = y;
                }
            }
        }
        return bb;
    }

    // Separable box filter of radius r (r = 0 returns the input). Reduces pixel noise
    // before per-pixel coverage and shape measurements.
    static float[] boxSmooth(float[] a, int w, int h, int r) {
        if (r <= 0) return a;
        float[] tmp = new float[a.length];
        float[] out = new float[a.length];
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                double s = 0;
                int c = 0;
                int xa = Math.max(0, x - r);
                int xb = Math.min(w - 1, x + r);
                for (int xx = xa; xx <= xb; xx++) { s += a[row + xx]; c++; }
                tmp[row + x] = (float) (s / c);
            }
        }
        for (int y = 0; y < h; y++) {
            int ya = Math.max(0, y - r);
            int yb = Math.min(h - 1, y + r);
            for (int x = 0; x < w; x++) {
                double s = 0;
                int c = 0;
                for (int yy = ya; yy <= yb; yy++) { s += tmp[yy * w + x]; c++; }
                out[y * w + x] = (float) (s / c);
            }
        }
        return out;
    }

    // Median value per label over its pixel list (NaN if empty). Robust to a few bright
    // puncta (e.g. lipofuscin granules) that would inflate the mean.
    static double[] medianOver(float[] v, int[] start, int[] pix, int n) {
        double[] m = new double[n];
        int maxLen = 1;
        for (int i = 0; i < n; i++) maxLen = Math.max(maxLen, start[i + 1] - start[i]);
        float[] buf = new float[maxLen];
        for (int i = 0; i < n; i++) {
            int a = start[i];
            int b = start[i + 1];
            if (b <= a) { m[i] = Double.NaN; continue; }
            int k = 0;
            for (int j = a; j < b; j++) { buf[k] = v[pix[j]]; k++; }
            java.util.Arrays.sort(buf, 0, k);
            m[i] = buf[(int) Math.floor(0.5d * (k - 1))];
        }
        return m;
    }

    // Mean value per label over its pixel list (NaN if the label has no pixels)
    static double[] meanOver(float[] v, int[] start, int[] pix, int n) {
        double[] m = new double[n];
        for (int i = 0; i < n; i++) {
            int a = start[i];
            int b = start[i + 1];
            if (b <= a) { m[i] = Double.NaN; continue; }
            double s = 0;
            for (int j = a; j < b; j++) s += v[pix[j]];
            m[i] = s / (b - a);
        }
        return m;
    }

    // Mean value inside a small disk of radius rPx around (cx, cy), using only pixels of
    // the cell's own label (so a neighbouring nucleus never contributes). NaN if empty.
    static double[] diskMean(float[] v, int w, int h, int[] lab, double[] cx, double[] cy, double rPx) {
        int n = cx.length;
        double[] out = new double[n];
        double r2 = rPx * rPx;
        for (int i = 0; i < n; i++) {
            int x0 = Math.max(0, (int) Math.floor(cx[i] - rPx));
            int x1 = Math.min(w - 1, (int) Math.ceil(cx[i] + rPx));
            int y0 = Math.max(0, (int) Math.floor(cy[i] - rPx));
            int y1 = Math.min(h - 1, (int) Math.ceil(cy[i] + rPx));
            double s = 0;
            int c = 0;
            for (int y = y0; y <= y1; y++) {
                double dy = y + 0.5d - cy[i];
                for (int x = x0; x <= x1; x++) {
                    double dx = x + 0.5d - cx[i];
                    int k = y * w + x;
                    if (dx * dx + dy * dy <= r2 && lab[k] == i + 1) {
                        s += v[k];
                        c++;
                    }
                }
            }
            out[i] = c == 0 ? Double.NaN : s / c;
        }
        return out;
    }

    // Halo test for false nuclei. For each object, find the brightest touching object
    // (centroids closer than rad[i] + rad[j] + gapPx). Returns
    //   out[0][i] = above[i] / above[brightest touching neighbour] (NaN if none is brighter)
    //   out[1][i] = far-side retention: (median of the object's 30% of pixels FARTHEST from that
    //               neighbour - bg[i]) / above[i]. A glow fades to background away from the
    //               bright nucleus (low, ~0-0.3); a real nucleus stays bright across (~0.8-1).
    static double[][] haloStats(float[] v, int w, int[] start, int[] pix, int n,
                                double[] cx, double[] cy, double[] rad, double[] above, double[] bg, double gapPx) {
        double[][] out = new double[2][n];
        int maxLen = 1;
        for (int i = 0; i < n; i++) maxLen = Math.max(maxLen, start[i + 1] - start[i]);
        double[] dist = new double[maxLen];
        double[] dsort = new double[maxLen];
        float[] far = new float[maxLen];
        for (int i = 0; i < n; i++) {
            out[0][i] = Double.NaN;
            out[1][i] = Double.NaN;
            if (Double.isNaN(above[i])) continue;
            int best = -1;
            double bestAbove = Double.NEGATIVE_INFINITY;
            for (int j = 0; j < n; j++) {
                if (j == i || Double.isNaN(above[j])) continue;
                double dx = cx[i] - cx[j];
                double dy = cy[i] - cy[j];
                double lim = rad[i] + rad[j] + gapPx;
                if (dx * dx + dy * dy <= lim * lim && above[j] > bestAbove) {
                    best = j;
                    bestAbove = above[j];
                }
            }
            if (best < 0 || bestAbove <= above[i] || bestAbove <= 0) continue;
            out[0][i] = above[i] / bestAbove;
            int a = start[i];
            int b = start[i + 1];
            int m = b - a;
            if (m < 5 || above[i] <= 0 || Double.isNaN(bg[i])) continue;
            for (int q = 0; q < m; q++) {
                int k = pix[a + q];
                int x = k % w;
                int y = Math.floorDiv(k, w);
                double ddx = x + 0.5d - cx[best];
                double ddy = y + 0.5d - cy[best];
                dist[q] = Math.sqrt(ddx * ddx + ddy * ddy);
                dsort[q] = dist[q];
            }
            java.util.Arrays.sort(dsort, 0, m);
            double thr = dsort[(int) Math.floor(0.7d * (m - 1))];
            int f = 0;
            for (int q = 0; q < m; q++) {
                if (dist[q] >= thr) { far[f] = v[pix[a + q]]; f++; }
            }
            java.util.Arrays.sort(far, 0, f);
            double farMedian = far[(int) Math.floor(0.5d * (f - 1))];
            out[1][i] = (farMedian - bg[i]) / above[i];
        }
        return out;
    }

    // Median of a thin shell just OUTSIDE each region: pixels between gapPx and gapPx+widthPx from the
    // region (3-4 chamfer distance, ~Euclidean), excluding pixels of any region in exclLab. If fewer
    // than 5 such pixels exist (dense tissue), the shell is taken again excluding only fallbackLab
    // (other nuclei). Returns out[0] = shell median (NaN if still < 5 pixels),
    // out[1] = 0 normal shell, 1 fallback shell, NaN no shell.
    static double[][] shellMedian(float[] v, int w, int h, int[] exclLab, int[] fallbackLab,
                                  int[] start, int[] pix, int n, int gapPx, int widthPx) {
        double[][] out = new double[2][n];
        int pad = gapPx + widthPx + 1;
        int inf = 1 << 29;
        int g3 = 3 * gapPx;
        int o3 = 3 * (gapPx + widthPx);
        for (int i = 0; i < n; i++) {
            out[0][i] = Double.NaN;
            out[1][i] = Double.NaN;
            int a = start[i];
            int b = start[i + 1];
            if (b <= a) continue;
            int x0 = Integer.MAX_VALUE;
            int x1 = -1;
            int y0 = Integer.MAX_VALUE;
            int y1 = -1;
            for (int q = a; q < b; q++) {
                int k = pix[q];
                int x = k % w;
                int y = Math.floorDiv(k, w);
                if (x < x0) x0 = x;
                if (x > x1) x1 = x;
                if (y < y0) y0 = y;
                if (y > y1) y1 = y;
            }
            int bx0 = Math.max(0, x0 - pad);
            int bx1 = Math.min(w - 1, x1 + pad);
            int by0 = Math.max(0, y0 - pad);
            int by1 = Math.min(h - 1, y1 + pad);
            int bw = bx1 - bx0 + 1;
            int bh = by1 - by0 + 1;
            int[] d = new int[bw * bh];
            java.util.Arrays.fill(d, inf);
            for (int q = a; q < b; q++) {
                int k = pix[q];
                int x = k % w;
                int y = Math.floorDiv(k, w);
                d[(y - by0) * bw + (x - bx0)] = 0;
            }
            for (int y = 0; y < bh; y++) for (int x = 0; x < bw; x++) {
                int k = y * bw + x;
                if (x > 0) d[k] = Math.min(d[k], d[k - 1] + 3);
                if (y > 0) {
                    d[k] = Math.min(d[k], d[k - bw] + 3);
                    if (x > 0) d[k] = Math.min(d[k], d[k - bw - 1] + 4);
                    if (x < bw - 1) d[k] = Math.min(d[k], d[k - bw + 1] + 4);
                }
            }
            for (int y = bh - 1; y >= 0; y--) for (int x = bw - 1; x >= 0; x--) {
                int k = y * bw + x;
                if (x < bw - 1) d[k] = Math.min(d[k], d[k + 1] + 3);
                if (y < bh - 1) {
                    d[k] = Math.min(d[k], d[k + bw] + 3);
                    if (x < bw - 1) d[k] = Math.min(d[k], d[k + bw + 1] + 4);
                    if (x > 0) d[k] = Math.min(d[k], d[k + bw - 1] + 4);
                }
            }
            float[] buf = new float[bw * bh];
            for (int attempt = 0; attempt < 2; attempt++) {
                int[] excl = attempt == 0 ? exclLab : fallbackLab;
                int m = 0;
                for (int y = 0; y < bh; y++) for (int x = 0; x < bw; x++) {
                    int dd = d[y * bw + x];
                    int k = (y + by0) * w + (x + bx0);
                    if (dd > g3 && dd <= o3 && excl[k] == 0) { buf[m] = v[k]; m++; }
                }
                if (m >= 5) {
                    java.util.Arrays.sort(buf, 0, m);
                    out[0][i] = buf[(int) Math.floor(0.5d * (m - 1))];
                    out[1][i] = attempt;
                    break;
                }
            }
        }
        return out;
    }

    // Fraction of each label's pixels with value >= cutoff[i]
    static double[] coverage(float[] v, int[] start, int[] pix, int n, double[] cutoff) {
        double[] f = new double[n];
        for (int i = 0; i < n; i++) {
            int a = start[i];
            int b = start[i + 1];
            if (b <= a || Double.isNaN(cutoff[i])) { f[i] = Double.NaN; continue; }
            int c = 0;
            for (int j = a; j < b; j++) if (v[pix[j]] >= cutoff[i]) c++;
            f[i] = c / (double) (b - a);
        }
        return f;
    }

    // Fraction of each label's pixels that fall inside a mask (e.g. manual artifact areas)
    static double[] maskFraction(boolean[] mask, int[] start, int[] pix, int n) {
        double[] f = new double[n];
        for (int i = 0; i < n; i++) {
            int a = start[i];
            int b = start[i + 1];
            if (b <= a) { f[i] = 0; continue; }
            int c = 0;
            for (int j = a; j < b; j++) if (mask[pix[j]]) c++;
            f[i] = c / (double) (b - a);
        }
        return f;
    }

    // Local background per cell and channel from a ring of width ringPx around the cell.
    // Ring pixels exclude the cell itself and every nucleus (neighbouring nuclei would
    // otherwise bias the background). Falls back to excluding only the cell itself when
    // fewer than minRing pixels remain (very dense tissue).
    // Returns out[c] = percentile pct[c] of channel c (its background), out[nCh + c] = ring median,
    // out[2*nCh] = number of ring pixels used.
    static double[][] ringStats(float[][] ch, int w, int h, int[] nucLab, int[] cellLab,
                                int[][] bb, int n, int ringPx, double[] pct, int minRing) {
        int nCh = ch.length;
        double[][] out = new double[2 * nCh + 1][n];
        int maxArea = 1;
        for (int i = 0; i < n; i++) {
            if (bb[1][i] < 0) continue;
            int bw = bb[1][i] - bb[0][i] + 1 + 2 * ringPx;
            int bh = bb[3][i] - bb[2][i] + 1 + 2 * ringPx;
            if (bw * bh > maxArea) maxArea = bw * bh;
        }
        int[] idx = new int[maxArea];
        float[] buf = new float[maxArea];
        for (int i = 0; i < n; i++) {
            if (bb[1][i] < 0) {
                for (int c = 0; c < 2 * nCh + 1; c++) out[c][i] = Double.NaN;
                continue;
            }
            int x0 = Math.max(0, bb[0][i] - ringPx);
            int x1 = Math.min(w - 1, bb[1][i] + ringPx);
            int y0 = Math.max(0, bb[2][i] - ringPx);
            int y1 = Math.min(h - 1, bb[3][i] + ringPx);
            int m = 0;
            for (int pass = 0; pass < 2; pass++) {
                if (pass == 1 && m >= minRing) break;
                m = 0;
                for (int y = y0; y <= y1; y++) {
                    int row = y * w;
                    for (int x = x0; x <= x1; x++) {
                        int k = row + x;
                        if (cellLab[k] == i + 1) continue;
                        if (pass == 0 && nucLab[k] != 0) continue;
                        idx[m] = k;
                        m++;
                    }
                }
            }
            out[2 * nCh][i] = m;
            for (int c = 0; c < nCh; c++) {
                if (m == 0) { out[c][i] = Double.NaN; out[nCh + c][i] = Double.NaN; continue; }
                float[] a = ch[c];
                for (int j = 0; j < m; j++) buf[j] = a[idx[j]];
                java.util.Arrays.sort(buf, 0, m);
                int pi = (int) Math.min(m - 1, Math.floor(pct[c] * m));
                int mi = (int) Math.min(m - 1, Math.floor(0.5d * m));
                out[c][i] = buf[pi];
                out[nCh + c][i] = buf[mi];
            }
        }
        return out;
    }

    // Shape of the signal around each nucleus, inside a disk of radius rPx.
    // Weight of a pixel = max(0, value - cutoff[i]), so only above-cutoff signal counts.
    // Pixels belonging to OTHER cells flagged in 'hide' (e.g. other mCherry candidates)
    // are ignored, so a neighbouring positive soma does not distort this cell's shape,
    // while fibres crossing unlabelled tissue or negative cells stay visible.
    // Returns out[0] = distance (px) of the weighted signal centroid from (cx, cy),
    //         out[1] = elongation sqrt(lambda1/lambda2) of the weighted second moments
    //                  (1 = round blob, large = line-like, e.g. a fibre), capped at 99,
    //         out[2], out[3] = x, y of the weighted signal centroid (analysis pixels).
    // NaN when there is no above-cutoff signal or compute[i] is false.
    static double[][] shape(float[] v, int w, int h, int[] cellLab, boolean[] hide,
                            double[] cx, double[] cy, double[] cutoff, double rPx, boolean[] compute) {
        int n = cx.length;
        double[][] out = new double[4][n];
        double r2 = rPx * rPx;
        for (int i = 0; i < n; i++) {
            out[0][i] = Double.NaN;
            out[1][i] = Double.NaN;
            out[2][i] = Double.NaN;
            out[3][i] = Double.NaN;
            if (!compute[i] || Double.isNaN(cutoff[i])) continue;
            int x0 = Math.max(0, (int) Math.floor(cx[i] - rPx));
            int x1 = Math.min(w - 1, (int) Math.ceil(cx[i] + rPx));
            int y0 = Math.max(0, (int) Math.floor(cy[i] - rPx));
            int y1 = Math.min(h - 1, (int) Math.ceil(cy[i] + rPx));
            double sw = 0;
            double sx = 0;
            double sy = 0;
            double sxx = 0;
            double syy = 0;
            double sxy = 0;
            for (int y = y0; y <= y1; y++) {
                double dy = y + 0.5d - cy[i];
                int row = y * w;
                for (int x = x0; x <= x1; x++) {
                    double dx = x + 0.5d - cx[i];
                    if (dx * dx + dy * dy > r2) continue;
                    int k = row + x;
                    int l = cellLab[k];
                    if (l > 0 && l != i + 1 && hide[l - 1]) continue;
                    double wt = v[k] - cutoff[i];
                    if (wt <= 0) continue;
                    sw += wt; sx += wt * dx; sy += wt * dy;
                    sxx += wt * dx * dx; syy += wt * dy * dy; sxy += wt * dx * dy;
                }
            }
            if (sw <= 0) continue;
            double mx = sx / sw;
            double my = sy / sw;
            double cxx = sxx / sw - mx * mx;
            double cyy = syy / sw - my * my;
            double cxy = sxy / sw - mx * my;
            double tr = 0.5d * (cxx + cyy);
            double d = Math.sqrt(Math.max(0, 0.25d * (cxx - cyy) * (cxx - cyy) + cxy * cxy));
            double l1 = tr + d;
            double l2 = tr - d;
            out[0][i] = Math.sqrt(mx * mx + my * my);
            out[2][i] = cx[i] + mx;
            out[3][i] = cy[i] + my;
            out[1][i] = l2 <= 1e-9d ? 99.0d : Math.min(99.0d, Math.sqrt(l1 / l2));
        }
        return out;
    }
}

return ICHNOSPixelOps
