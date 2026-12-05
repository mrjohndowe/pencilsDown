package com.pencilsdown.app.social

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class Post(
    val id: String,
    val author: String,
    val caption: String,
    val artwork: String?,
    val reactions: Int,
    val liked: Boolean,
    val comments: List<String>,
    val following: Boolean,
    val nsfw: Boolean = false
)

interface SocialRepository {
    suspend fun feed(): List<Post>
    suspend fun loadArtwork(post: Post): ByteArray?
    suspend fun publish(caption: String, artwork: ByteArray, nsfw: Boolean)
    suspend fun toggleLike(postId: String)
    suspend fun comment(postId: String, message: String)
    suspend fun toggleFollow(author: String)
}

class LocalSocialRepository(context: Context) : SocialRepository {
    private val preferences = context.getSharedPreferences("community_preview", Context.MODE_PRIVATE)
    private val directory = File(context.filesDir, "posts").apply { mkdirs() }

    private fun read(): List<Post> {
        val rows = JSONArray(preferences.getString("posts", "[]"))
        val follows = preferences.getStringSet("following", emptySet()).orEmpty()
        return List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            val author = row.getString("author")
            val comments = row.getJSONArray("comments")
            Post(row.getString("id"), author, row.getString("caption"),
                row.optString("art").ifBlank { null }, row.getInt("reactions"), row.getBoolean("liked"),
                List(comments.length()) { comments.getString(it) }, author in follows, row.optBoolean("nsfw"))
        }
    }

    override suspend fun feed() = read().sortedByDescending { it.reactions }

    override suspend fun loadArtwork(post: Post): ByteArray? {
        if (post.artwork == null) return null
        val image = File(directory, "${post.id}.png")
        return if (image.isFile) image.readBytes() else null
    }

    override suspend fun publish(caption: String, artwork: ByteArray, nsfw: Boolean) {
        val id = UUID.randomUUID().toString()
        val file = File(directory, "$id.png")
        file.writeBytes(artwork)
        try {
            write(listOf(Post(id, "You", caption, id, 0, false, emptyList(), false, nsfw)) + read())
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }

    override suspend fun toggleLike(postId: String) = update(postId) {
        it.copy(liked = !it.liked, reactions = it.reactions + if (it.liked) -1 else 1)
    }

    override suspend fun comment(postId: String, message: String) = update(postId) {
        it.copy(comments = it.comments + message.trim())
    }

    override suspend fun toggleFollow(author: String) {
        val follows = preferences.getStringSet("following", emptySet()).orEmpty().toMutableSet()
        if (!follows.add(author)) follows.remove(author)
        check(preferences.edit().putStringSet("following", follows).commit())
    }

    private fun update(postId: String, change: (Post) -> Post) =
        write(read().map { if (it.id == postId) change(it) else it })

    private fun write(posts: List<Post>) {
        val rows = JSONArray()
        for (post in posts) rows.put(
            JSONObject().put("id", post.id).put("author", post.author).put("caption", post.caption)
                .put("art", post.artwork.orEmpty()).put("reactions", post.reactions)
                .put("liked", post.liked).put("comments", JSONArray(post.comments)).put("nsfw", post.nsfw)
        )
        check(preferences.edit().putString("posts", rows.toString()).commit())
    }

    fun installExamples() {
        if (preferences.contains("posts")) return
        write(listOf(
            Post("demo-flower", "Mina · sample artist", "Petals from a walk around the block.", null, 12, false, emptyList(), false),
            Post("demo-citrus", "Jo · sample artist", "A little color for a cloudy morning.", null, 8, false, emptyList(), false)
        ))
    }
}


