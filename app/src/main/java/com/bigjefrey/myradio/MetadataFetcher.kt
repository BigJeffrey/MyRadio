package com.bigjefrey.myradio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

import org.json.JSONObject
import java.io.IOException

// A data class to hold our parsed metadata
data class SongMetadata(
    val title: String,
    val artist: String,
    val coverUrl: String?
)

object MetadataFetcher {
    private const val METADATA_URL = "https://rds.eurozet.pl/reader/var/antyradio.json?callback=rdsData"
    private val client = OkHttpClient()

    // The callback will be executed on the main thread with the result
    fun fetch(callback: (Result<SongMetadata>) -> Unit) {
        val request = Request.Builder().url(METADATA_URL).build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                callback(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    var body = response.body?.string() ?: return

                    if (body.startsWith("rdsData(")) {
                        body = body.substringAfter("rdsData(").substringBeforeLast(")")
                    }

                    val json = JSONObject(body)
                    val now = json.getJSONObject("now")

                    callback(
                        Result.success(
                            SongMetadata(
                                title = now.getString("title"),
                                artist = now.getString("artist"),
                                coverUrl = now.optString("img", null)
                            )
                        )
                    )
                } catch (e: Exception) {
                    callback(Result.failure(e))
                }
            }
        })
    }

    // Downloads an image from a given URL
    fun downloadImage(url: String, callback: (Result<Bitmap>) -> Unit) {
        val request = Request.Builder().url(url).build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                callback(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                if (!response.isSuccessful) {
                    callback(Result.failure(IOException("Failed to download image: $response")))
                    return
                }
                val inputStream = response.body?.byteStream()
                inputStream?.let {
                    val bitmap = BitmapFactory.decodeStream(it)
                    callback(Result.success(bitmap))
                } ?: callback(Result.failure(IOException("Image response body is null")))
            }
        })
    }
}
