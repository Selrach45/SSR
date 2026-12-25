package com.selrachani.mobile.nativeplayer

import android.content.Context
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLES30
import android.os.Build
import android.os.PowerManager
import android.util.Log

/**
 * SSR (Selrach Super Resolution) do celular. Uma rede pequena lê só o brilho do vídeo e devolve o detalhe que falta;
 * o último passo soma esse detalhe ao bicúbico, direto no tamanho da tela. Tudo entre os passos fica em 8 bits,
 * que gasta bem menos memória e bateria que ponto flutuante.
 *
 * Níveis: 2 = rede principal, 1 = rede leve, 0 = só bicúbico com nitidez (o upscale antigo). O nível cai sozinho quando
 * a placa demora demais, com o modo de economia de energia ligado ou com o aparelho quente.
 *
 * Todas as funções rodam na thread de GL de quem usa, com contexto OpenGL ES 3.
 */
class SsrRenderer(private val context: Context, private val cinema: Boolean, private val external: Boolean) {
    private class Pass(val program: Int) {
        val t0 = GLES20.glGetUniformLocation(program, "t0")
        val t1 = GLES20.glGetUniformLocation(program, "t1")
    }

    private class Target(val textures: IntArray, val frameBuffer: Int)

    private val sourceTarget = if (external) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GLES20.GL_TEXTURE_2D
    private val header = if (external) {
        "#version 300 es\n#extension GL_OES_EGL_image_external_essl3 : require\nprecision highp float;\nuniform samplerExternalOES src;\n"
    } else {
        "#version 300 es\nprecision highp float;\nuniform sampler2D src;\n"
    }
    private var level = -1
    private var sharpInUse = false
    private var luma = 0
    private var finish = 0
    private var basic = 0
    private var layers = emptyList<Pass>()
    private var lumaTarget: Target? = null
    private var features = emptyList<Target>()
    private var residual: Target? = null
    private var width = 0
    private var height = 0
    private val inputSize = FloatArray(2)
    private val vertexArray = IntArray(1)
    private val identity = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
    private val power = context.getSystemService(PowerManager::class.java)

    // Medição: só no começo e de tempos em tempos (a consulta também custa).
    private val canMeasure = GLES20.glGetString(GLES20.GL_EXTENSIONS)?.contains("GL_EXT_disjoint_timer_query") == true
    private val query = IntArray(1)
    private var queryPending = false
    private var frame = 0L
    private var samples = FloatArray(0)

    init {
        GLES30.glGenVertexArrays(1, vertexArray, 0)
        // Sem como medir o tempo da placa, fica na rede leve.
        if (canMeasure) GLES30.glGenQueries(1, query, 0) else maxLevel = minOf(maxLevel, 1)
    }

    /** Desenha no framebuffer e na área (viewport) que já estiverem ligados. */
    fun draw(texture: Int, matrix: FloatArray?, inputWidth: Int, inputHeight: Int) {
        val frameBuffer = IntArray(1)
        val viewport = IntArray(4)
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, frameBuffer, 0)
        GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, viewport, 0)
        if (frame % 48L == 0L) reviewPower()
        inputSize[0] = inputWidth.toFloat()
        inputSize[1] = inputHeight.toFloat()
        ensure(inputWidth, inputHeight)
        // Vídeo pequeno na tela (celular em pé, janela flutuante): a rede não mostraria diferença, só gastaria bateria.
        val shown = displayHeight.let { if (it > 0) minOf(it, viewport[3]) else viewport[3] }
        val network = level > 0 && shown * 8 >= inputHeight * 9
        val measuring = network && startMeasure()
        val blend = GLES20.glIsEnabled(GLES20.GL_BLEND)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES30.glBindVertexArray(vertexArray[0])
        val transform = matrix ?: identity

        if (network) {
            GLES20.glViewport(0, 0, width, height)
            var from = requireNotNull(lumaTarget)
            begin(from, luma)
            bindSource(luma, texture, transform)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 3)
            layers.forEachIndexed { index, pass ->
                val to = if (index == layers.lastIndex) requireNotNull(residual) else features[index % 2]
                begin(to, pass.program)
                bindTexture(0, from.textures[0], pass.t0)
                if (from.textures.size > 1) bindTexture(1, from.textures[1], pass.t1)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 3)
                from = to
            }
        }

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, frameBuffer[0])
        GLES20.glViewport(viewport[0], viewport[1], viewport[2], viewport[3])
        val last = if (network) finish else basic
        GLES20.glUseProgram(last)
        bindSource(last, texture, transform)
        if (network) bindTexture(1, requireNotNull(residual).textures[0], GLES20.glGetUniformLocation(finish, "detail"))
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 3)

        GLES30.glBindVertexArray(0)
        for (unit in 1 downTo 0) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }
        if (blend) GLES20.glEnable(GLES20.GL_BLEND)
        if (measuring) endMeasure()
        frame += 1
    }

    fun release() {
        freeSize()
        freePrograms()
        GLES30.glDeleteVertexArrays(1, vertexArray, 0)
        if (canMeasure) GLES30.glDeleteQueries(1, query, 0)
    }

    private fun ensure(inputWidth: Int, inputHeight: Int) {
        val wanted = if (saving) 0 else maxLevel
        val wantSharp = sharp && !cinema
        if (wanted != level || wantSharp != sharpInUse) {
            freePrograms()
            freeSize()
            basic = link(header + FINISH_BASIC)
            if (wanted > 0) {
                finish = link(header + FINISH)
                luma = link(header + LUMA)
                val source = if (cinema) { if (wanted == 2) SsrShaders.CINEMA else SsrShaders.CINEMA_LIGHT }
                    else if (wantSharp) { if (wanted == 2) SsrShaders.SHARP else SsrShaders.SHARP_LIGHT }
                    else if (wanted == 2) SsrShaders.ANIME else SsrShaders.ANIME_LIGHT
                layers = source.map { Pass(link(it)) }
            }
            level = wanted
            sharpInUse = wantSharp
            activeLevel = wanted
            samples = FloatArray(0)
            frame = 0L
            Log.i(TAG, "SSR ${if (cinema) "Cinema" else if (wantSharp) "Anime Nítido" else "Anime"} nível $level, ${inputWidth}x$inputHeight")
        }
        if (level == 0 || width == inputWidth && height == inputHeight && residual != null) return
        freeSize()
        width = inputWidth
        height = inputHeight
        lumaTarget = target(GLES30.GL_R8, GLES30.GL_RED, 1)
        features = List(minOf(2, layers.size - 1)) { target(GLES30.GL_RGBA8, GLES20.GL_RGBA, 2) }
        residual = target(GLES30.GL_RGBA8, GLES20.GL_RGBA, 1)
    }

    private fun reviewPower() {
        val manager = power ?: return
        val hot = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && manager.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        saving = manager.isPowerSaveMode || hot
    }

    // --- Tempo da placa

    private fun startMeasure(): Boolean {
        if (!canMeasure || level == 0) return false
        if (queryPending) {
            val done = IntArray(1)
            GLES30.glGetQueryObjectuiv(query[0], GLES30.GL_QUERY_RESULT_AVAILABLE, done, 0)
            if (done[0] == 0) return false
            GLES30.glGetQueryObjectuiv(query[0], GLES30.GL_QUERY_RESULT, done, 0)
            queryPending = false
            val disjoint = IntArray(1)
            GLES20.glGetIntegerv(GL_GPU_DISJOINT, disjoint, 0)
            if (disjoint[0] == 0) decide((done[0].toLong() and 0xffffffffL) / 1_000_000f)
        }
        // Os primeiros quadros pagam a preparação; depois de decidir, mede só um quadro a cada 12.
        if (frame < 24L || decided && frame % 12L != 0L) return false
        GLES30.glBeginQuery(GL_TIME_ELAPSED, query[0])
        return true
    }

    private fun endMeasure() {
        GLES30.glEndQuery(GL_TIME_ELAPSED)
        queryPending = true
    }

    private fun decide(milliseconds: Float) {
        samples += milliseconds
        if (samples.size < 24) return
        val typical = samples.sorted()[samples.size / 2]
        samples = FloatArray(0)
        lastMilliseconds = typical
        decided = true
        if (typical > (if (level == 2) MAIN_LIMIT_MS else LIMIT_MS)) {
            maxLevel = level - 1
            decided = false
            Log.i(TAG, "SSR levou $typical ms por quadro; desce para o nível $maxLevel")
        } else {
            Log.d(TAG, "SSR nível $level: $typical ms por quadro")
        }
    }

    // --- GL

    private fun begin(target: Target, program: Int) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target.frameBuffer)
        // O conteúdo antigo não importa: sem isto a placa relê a imagem inteira da memória.
        GLES30.glInvalidateFramebuffer(GLES20.GL_FRAMEBUFFER, target.textures.size, ATTACHMENTS, 0)
        GLES20.glUseProgram(program)
    }

    private fun bindSource(program: Int, texture: Int, matrix: FloatArray) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(sourceTarget, texture)
        // O bicúbico depende da filtragem linear da textura de entrada.
        GLES20.glTexParameteri(sourceTarget, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(sourceTarget, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(sourceTarget, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(sourceTarget, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "src"), 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "matrix"), 1, false, matrix, 0)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "size"), inputSize[0], inputSize[1])
    }

    private fun bindTexture(unit: Int, texture: Int, location: Int) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLES20.glUniform1i(location, unit)
    }

    private fun target(internalFormat: Int, format: Int, count: Int): Target {
        val textures = IntArray(count)
        GLES20.glGenTextures(count, textures, 0)
        val frameBuffer = IntArray(1)
        GLES20.glGenFramebuffers(1, frameBuffer, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, frameBuffer[0])
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        textures.forEachIndexed { index, texture ->
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
            GLES30.glTexStorage2D(GLES20.GL_TEXTURE_2D, 1, internalFormat, width, height)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, ATTACHMENTS[index], GLES20.GL_TEXTURE_2D, texture, 0)
        }
        GLES30.glDrawBuffers(count, ATTACHMENTS, 0)
        val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
        check(status == GLES20.GL_FRAMEBUFFER_COMPLETE) { "SSR sem framebuffer ($status)" }
        return Target(textures, frameBuffer[0])
    }

    private fun freeSize() {
        (listOfNotNull(lumaTarget, residual) + features).forEach { target ->
            GLES20.glDeleteFramebuffers(1, intArrayOf(target.frameBuffer), 0)
            GLES20.glDeleteTextures(target.textures.size, target.textures, 0)
        }
        lumaTarget = null
        residual = null
        features = emptyList()
    }

    private fun freePrograms() {
        if (luma != 0) GLES20.glDeleteProgram(luma)
        if (finish != 0) GLES20.glDeleteProgram(finish)
        if (basic != 0) GLES20.glDeleteProgram(basic)
        layers.forEach { GLES20.glDeleteProgram(it.program) }
        luma = 0
        finish = 0
        basic = 0
        layers = emptyList()
    }

    private fun link(fragmentSource: String): Int {
        val vertex = compile(GLES20.GL_VERTEX_SHADER, VERTEX)
        val fragment = compile(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vertex)
        GLES20.glAttachShader(program, fragment)
        GLES20.glLinkProgram(program)
        GLES20.glDeleteShader(vertex)
        GLES20.glDeleteShader(fragment)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(program)
            GLES20.glDeleteProgram(program)
            error("SSR não ligou: $log")
        }
        return program
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            error("SSR não compilou: $log")
        }
        return shader
    }

    companion object {
        private const val TAG = "SelrachSSR"
        private const val GL_TIME_ELAPSED = 0x88BF
        private const val GL_GPU_DISJOINT = 0x8FBB
        /**
         * Um quadro a 24 por segundo dura 41 ms. A placa trabalha na menor velocidade que dá conta, então uns 20 ms são
         * normais até em aparelho simples. Passando de [MAIN_LIMIT_MS] ela começa a acelerar e gastar. Medido no player de
         * um Galaxy A05 em 480p: a principal leva 22 ms a 330 MHz e a leve 19 ms a 305 MHz (o mínimo é 299).
         */
        private const val MAIN_LIMIT_MS = 23f
        private const val LIMIT_MS = 30f
        private val ATTACHMENTS = intArrayOf(GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_COLOR_ATTACHMENT1)

        /** O maior nível que este aparelho aguenta; vale até o app fechar. */
        @Volatile private var maxLevel = 2
        /** Rede de anime escolhida no player: a fiel ou a de traço mais nítido. Troca no quadro seguinte. */
        @Volatile var sharp = false
        @Volatile private var saving = false
        @Volatile private var decided = false
        /** Altura do vídeo na tela, em pixels (0 = não se sabe). */
        @Volatile var displayHeight = 0
        /** Nível em uso e tempo da placa por quadro, para o menu do player. */
        @Volatile var activeLevel = 0
            private set
        @Volatile var lastMilliseconds = 0f
            private set

        fun supported(): Boolean = GLES20.glGetString(GLES20.GL_VERSION)?.let { "OpenGL ES 3" in it } == true

        private const val VERTEX = """#version 300 es
out highp vec2 uv;
void main() {
  uv = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
  gl_Position = vec4(uv * 2.0 - 1.0, 0.0, 1.0);
}
"""

        // Brilho na faixa 16-235, a mesma do treino.
        private const val LUMA = """
uniform mat4 matrix;
in highp vec2 uv;
out vec4 color;
void main() {
  // A primeira linha da rede é o topo da imagem, como no treino.
  vec3 rgb = texture(src, (matrix * vec4(uv.x, 1.0 - uv.y, 0.0, 1.0)).xy).rgb;
  color = vec4(0.062745 + 0.858824 * dot(rgb, vec3(0.2126, 0.7152, 0.0722)));
}
"""

        /** Catmull-Rom em 5 leituras. */
        private const val CUBIC = """
uniform mat4 matrix;
uniform vec2 size;
in highp vec2 uv;
out vec4 color;
vec3 fetch(vec2 at) { return texture(src, (matrix * vec4(at, 0.0, 1.0)).xy).rgb; }
vec3 cubic(vec2 texel, vec2 base, vec2 f) {
  vec2 w0 = f * (-0.5 + f * (1.0 - 0.5 * f));
  vec2 w1 = 1.0 + f * f * (-2.5 + 1.5 * f);
  vec2 w2 = f * (0.5 + f * (2.0 - 1.5 * f));
  vec2 w3 = f * f * (-0.5 + 0.5 * f);
  vec2 w12 = w1 + w2;
  vec2 p0 = (base - 0.5) * texel;
  vec2 p12 = (base + 0.5 + w2 / w12) * texel;
  vec2 p3 = (base + 2.5) * texel;
  vec3 sum = fetch(vec2(p12.x, p0.y)) * (w12.x * w0.y)
    + fetch(vec2(p0.x, p12.y)) * (w0.x * w12.y)
    + fetch(p12) * (w12.x * w12.y)
    + fetch(vec2(p3.x, p12.y)) * (w3.x * w12.y)
    + fetch(vec2(p12.x, p3.y)) * (w12.x * w3.y);
  return sum / (w12.x * w0.y + w0.x * w12.y + w12.x * w12.y + w3.x * w12.y + w12.x * w3.y);
}
"""

        // O detalhe vem numa grade 2x guardada em 4 canais; aqui vira uma leitura bilinear dela.
        // 0.436644 = metade da faixa do treino / 0.858824 (16-235) x 75% de força, a que mediu melhor em 1,5x.
        private const val FINISH = CUBIC + """
uniform highp sampler2D detail;
float at(ivec2 p) {
  p = clamp(p, ivec2(0), textureSize(detail, 0) * 2 - 1);
  return texelFetch(detail, p >> 1, 0)[(p.x & 1) + 2 * (p.y & 1)];
}
void main() {
  vec2 position = uv * size - 0.5;
  vec2 base = floor(position);
  vec2 fine = vec2(uv.x, 1.0 - uv.y) * size * 2.0 - 0.5;
  ivec2 p = ivec2(floor(fine));
  vec2 f = fract(fine);
  float d = mix(mix(at(p), at(p + ivec2(1, 0)), f.x), mix(at(p + ivec2(0, 1)), at(p + 1), f.x), f.y);
  color = vec4(clamp(cubic(1.0 / size, base, position - base) + (d - 0.501961) * 0.436644, 0.0, 1.0), 1.0);
}
"""

        // Sem rede: bicúbico + nitidez presa ao mínimo/máximo dos 4 pixels vizinhos.
        private const val FINISH_BASIC = CUBIC + """
void main() {
  vec2 texel = 1.0 / size;
  vec2 position = uv * size - 0.5;
  vec2 base = floor(position);
  vec2 f = position - base;
  vec3 smoothed = cubic(texel, base, f);
  vec2 nearest = (base + 0.5) * texel;
  vec3 a = fetch(nearest);
  vec3 b = fetch(nearest + vec2(texel.x, 0.0));
  vec3 c = fetch(nearest + vec2(0.0, texel.y));
  vec3 d = fetch(nearest + texel);
  vec3 bilinear = mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
  color = vec4(clamp(smoothed + (smoothed - bilinear) * 0.8, min(min(a, b), min(c, d)), max(max(a, b), max(c, d))), 1.0);
}
"""
    }
}
