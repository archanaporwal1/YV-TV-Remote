package com.example.remote.protocol

import com.google.protobuf.MessageLite
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

object DelimitedStreamHelper {

  private const val MAX_MESSAGE_SIZE_BYTES = 4 * 1024 * 1024

  fun writeMessage(outputStream: OutputStream, message: MessageLite) {
    val payload = message.toByteArray()
    writeDelimitedBytes(outputStream, payload)
  }

  fun writeDelimitedBytes(outputStream: OutputStream, payload: ByteArray) {
    val size = payload.size
    val varintLen = computeRawVarint32Size(size)
    val frame = ByteArray(varintLen + size)
    var value = size
    var idx = 0
    while (true) {
      if ((value and 0x7F.inv()) == 0) {
        frame[idx++] = value.toByte()
        break
      } else {
        frame[idx++] = ((value and 0x7F) or 0x80).toByte()
        value = value ushr 7
      }
    }
    payload.copyInto(frame, destinationOffset = idx)
    outputStream.write(frame)
    outputStream.flush()
  }

  private fun computeRawVarint32Size(value: Int): Int =
    when {
      (value and (0.inv() shl 7)) == 0 -> 1
      (value and (0.inv() shl 14)) == 0 -> 2
      (value and (0.inv() shl 21)) == 0 -> 3
      (value and (0.inv() shl 28)) == 0 -> 4
      else -> 5
    }

  fun readDelimitedBytes(inputStream: InputStream): ByteArray? {
    val firstByte = inputStream.read()
    if (firstByte == -1) {
      return null
    }

    val length = readRawVarint32(firstByte, inputStream)
    if (length < 0 || length > MAX_MESSAGE_SIZE_BYTES) {
      throw IOException("Invalid delimited protobuf frame length: $length")
    }

    val buffer = ByteArray(length)
    var totalRead = 0
    while (totalRead < length) {
      val read = inputStream.read(buffer, totalRead, length - totalRead)
      if (read == -1) {
        throw EOFException("Unexpected end of stream while reading $length-byte protobuf frame")
      }
      totalRead += read
    }
    return buffer
  }

  private fun readRawVarint32(firstByte: Int, inputStream: InputStream): Int {
    if ((firstByte and 0x80) == 0) {
      return firstByte
    }
    var result = firstByte and 0x7F
    var shift = 7
    while (shift < 32) {
      val next = inputStream.read()
      if (next == -1) {
        throw EOFException("Truncated varint32 header")
      }
      result = result or ((next and 0x7F) shl shift)
      if ((next and 0x80) == 0) {
        return result
      }
      shift += 7
    }
    // Consume any remaining continuation bytes up to 64-bit encoding
    for (i in 0 until 5) {
      val next = inputStream.read()
      if (next == -1) {
        throw EOFException("Truncated varint header")
      }
      if ((next and 0x80) == 0) {
        return result
      }
    }
    throw IOException("Malformed varint32 header")
  }
}
