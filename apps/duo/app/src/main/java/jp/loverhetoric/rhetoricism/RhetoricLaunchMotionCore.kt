// RhetoricISM — 起動演出（Android）の計算の核。画面にも Android にも触れない純粋な関数（JVM だけで試験できる）。
// 数値は RhetoricLaunchMotionTokens.kt（tokens/launch-motion.json から自動生成）だけを読む。
// Web・Apple・Flutter の部品と同じ手順で、試験で数値を突き合わせる。使い方と決まりは LAUNCH-MOTION.md。

package jp.loverhetoric.rhetoricism

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong

class RILaunchState(
    val outlineVisible: Double, val outlineOpacity: Double,
    val squareOpacity: Double,
    val dotOpacity: Double, val dotX: Double, val dotY: Double, val dotS: Double,
    val letterInOpacity: Double, val letterInY: Double,
    val iconX: Double, val iconY: Double, val iconS: Double,
    val wordX: Double,
    val LX: Double, val LY: Double, val LS: Double,
    /** 0xRRGGBB */
    val LColor: Long,
)

object RILaunch {

    /** CSS の cubic-bezier(x1, y1, x2, y2) と同じ緩急 */
    internal fun bezier(p: DoubleArray): (Double) -> Double {
        val x1 = p[0]; val y1 = p[1]; val x2 = p[2]; val y2 = p[3]
        val cx = 3 * x1; val bx = 3 * (x2 - x1) - cx; val ax = 1 - cx - bx
        val cy = 3 * y1; val by = 3 * (y2 - y1) - cy; val ay = 1 - cy - by
        fun sx(u: Double) = ((ax * u + bx) * u + cx) * u
        fun sy(u: Double) = ((ay * u + by) * u + cy) * u
        fun dx(u: Double) = (3 * ax * u + 2 * bx) * u + cx
        return { x ->
            if (x <= 0) 0.0
            else if (x >= 1) 1.0
            else {
                var u = x
                var result = Double.NaN
                for (i in 0 until 8) {
                    val e = sx(u) - x
                    if (abs(e) < 1e-9) { result = sy(u); break }
                    val d = dx(u)
                    if (abs(d) < 1e-9) break
                    u -= e / d
                }
                if (!result.isNaN()) result
                else {
                    var lo = 0.0; var hi = 1.0
                    u = x
                    for (i in 0 until 60) {
                        val e = sx(u)
                        if (abs(e - x) < 1e-9) break
                        if (e < x) lo = u else hi = u
                        u = (lo + hi) / 2
                    }
                    sy(u)
                }
            }
        }
    }

    private val ease: Map<String, (Double) -> Double> = RILaunchTokens.easing.mapValues { bezier(it.value) }
    private fun easeInOutCubic(t: Double) = if (t < 0.5) 4 * t * t * t else 1 - (-2 * t + 2).pow(3) / 2
    private fun smoothstep(a: Double, b: Double, x: Double): Double {
        val u = min(1.0, max(0.0, (x - a) / (b - a)))
        return u * u * (3 - 2 * u)
    }
    private fun lerp(a: DoubleArray, b: DoubleArray, f: Double) = DoubleArray(a.size) { a[it] + (b[it] - a[it]) * f }

    /** 区間ごとの緩急つきの補間。最初より前は最初の値、最後より後は最後の値のまま */
    internal fun sample(keys: List<RILaunchKey>, t: Double): DoubleArray {
        if (t <= keys[0].t) return keys[0].v.copyOf()
        val last = keys[keys.size - 1]
        if (t >= last.t) return last.v.copyOf()
        for (i in 0 until keys.size - 1) {
            val a = keys[i]; val b = keys[i + 1]
            if (t >= a.t && t < b.t) {
                val span = b.t - a.t
                if (span <= 0) return b.v.copyOf()
                val p = (t - a.t) / span
                val q = a.e?.let { ease.getValue(it)(p) } ?: p
                return lerp(a.v, b.v, q)
            }
        }
        return last.v.copyOf()
    }

    private fun rgb(c: Long) = doubleArrayOf(((c shr 16) and 0xFF).toDouble(), ((c shr 8) and 0xFF).toDouble(), (c and 0xFF).toDouble())
    // JavaScript の Math.round と同じ丸め（.5 は上へ）
    private fun jsRound(x: Double) = floor(x + 0.5)
    private fun mix(c0: Long, c1: Long, w: Double): DoubleArray = lerp(rgb(c0), rgb(c1), w).also { for (i in it.indices) it[i] = jsRound(it[i]) }

    // 幾何の定数（正本の式のまま）
    private val S = RILaunchTokens.iconSide
    private val Z = RILaunchTokens.introScale
    private val K = (S / 1000) * RILaunchTokens.inIconLScale / RILaunchTokens.LScale
    private val TX0 = RILaunchTokens.iconLeft + (S / 1000) * RILaunchTokens.inIconLX - RILaunchTokens.LTX * K
    private val TY0 = RILaunchTokens.iconTop + (S / 1000) * RILaunchTokens.inIconLY - RILaunchTokens.LTY * K
    private val A0 = RILaunchTokens.centerX + Z * RILaunchTokens.iconScaleBase
    private val B0 = RILaunchTokens.centerY * (1 - Z)
    private val DX0 = A0 + Z * RILaunchTokens.iconLeftShift - RILaunchTokens.wordShiftBase

    private class Travel(val icon: DoubleArray, val dx: Double, val L: DoubleArray, val w: Double)

    /** 工程④の i 番目の見本。正本は 60 個の見本のあいだを直線でつなぐ */
    private fun travelSample(i: Int): Travel {
        val n = RILaunchTokens.travelSamples
        val p = easeInOutCubic(i.toDouble() / n)
        val z = Z + (1 - Z) * p
        val a = A0 * (1 - p); val b = B0 * (1 - p); val dx = DX0 * (1 - p)
        val s1 = z * K; val x1 = z * TX0 + a; val y1 = z * TY0 + b
        val g = (RILaunchTokens.LHeadX + dx) - (s1 * RILaunchTokens.LHeadX + x1)
        val w = if (i == n) 1.0 else smoothstep(-RILaunchTokens.mergeBand, RILaunchTokens.mergeBand, g)
        return Travel(doubleArrayOf(a, b, z), dx, doubleArrayOf(x1 + (dx - x1) * w, y1 - y1 * w, s1 + (1 - s1) * w), w)
    }

    /** 時刻 t（秒）・地（"dark" / "light"）・時刻の表（省くと短縮版）の状態 */
    fun state(t: Double, theme: String, tl: RILaunchTimeline = RILaunchTokens.short): RILaunchState {
        val pal = RILaunchTokens.palette.getValue(theme)
        val o = sample(tl.outline, t)
        val sq = sample(tl.square, t)
        val df = sample(tl.dotFade, t)
        val d = sample(tl.dot, t)
        val li = sample(tl.letterIn, t)
        val n = RILaunchTokens.travelSamples
        val u = min(1.0, max(0.0, (t - tl.travelStart) / tl.travelDuration)) * n
        val i0 = min(n, floor(u).toInt()); val i1 = min(n, i0 + 1); val f = u - i0
        val s0 = travelSample(i0); val s1 = travelSample(i1)
        val icon = lerp(s0.icon, s1.icon, f)
        val l = lerp(s0.L, s1.L, f)
        val dx = s0.dx + (s1.dx - s0.dx) * f
        val c = lerp(mix(pal.LInsideIcon, pal.text, s0.w), mix(pal.LInsideIcon, pal.text, s1.w), f).map { jsRound(it).roundToLong() }
        return RILaunchState(
            1 - o[0], o[1], sq[0],
            df[0], d[0], d[1], d[2],
            li[0], li[1],
            icon[0], icon[1], icon[2], dx,
            l[0], l[1], l[2],
            (c[0] shl 16) or (c[1] shl 8) or c[2],
        )
    }
}
