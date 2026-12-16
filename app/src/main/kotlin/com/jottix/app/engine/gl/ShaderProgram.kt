package com.jottix.app.engine.gl

import android.opengl.GLES30
import android.util.Log

/**
 * Compiles, links, and caches uniform locations for an OpenGL ES 3.0 GLSL shader program.
 */
class ShaderProgram(
    vertexSource: String,
    fragmentSource: String,
    private val label: String,
) {
    val programId: Int
    private val uniformCache = HashMap<String, Int>()

    init {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertexSource)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragmentSource)
        val id = GLES30.glCreateProgram()
        GLES30.glAttachShader(id, vs)
        GLES30.glAttachShader(id, fs)
        GLES30.glLinkProgram(id)

        val status = IntArray(1)
        GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, status, 0)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)

        if (status[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(id)
            GLES30.glDeleteProgram(id)
            throw IllegalStateException("Failed to link shader [$label]: $log")
        }
        programId = id
    }

    fun use() {
        GLES30.glUseProgram(programId)
    }

    fun uniform(name: String): Int =
        uniformCache.getOrPut(name) {
            GLES30.glGetUniformLocation(programId, name)
        }

    fun release() {
        if (programId != 0) {
            GLES30.glDeleteProgram(programId)
        }
        uniformCache.clear()
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(shader)
            Log.e(TAG, "Shader compile error [$label]: $log")
            GLES30.glDeleteShader(shader)
            throw IllegalStateException("Failed to compile shader [$label]: $log")
        }
        return shader
    }

    companion object {
        private const val TAG = "JottixShader"
    }
}
