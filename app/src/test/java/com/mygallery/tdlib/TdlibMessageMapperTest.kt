package com.mygallery.tdlib

import com.mygallery.core.domain.DownloadState
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TdlibMessageMapperTest {
    @Test
    fun `photo maps minithumbnail a smaller size and the full file independently`() {
        val message = JSONObject(
            """
            {
              "chat_id": -100123,
              "id": 42,
              "date": 1767225600,
              "content": {
                "@type": "messagePhoto",
                "photo": {
                  "minithumbnail": {"width": 20, "height": 10, "data": "bWluaQ=="},
                  "sizes": [
                    {
                      "width": 160,
                      "height": 160,
                      "photo": {
                        "id": 1,
                        "size": 100,
                        "remote": {"id": "small-remote-file", "unique_id": "small-remote"},
                        "local": {"is_downloading_completed": false}
                      }
                    },
                    {
                      "width": 1280,
                      "height": 720,
                      "photo": {
                        "id": 2,
                        "size": 1000,
                        "remote": {"id": "full-remote-file", "unique_id": "full-remote"},
                        "local": {"is_downloading_completed": true, "path": "/tmp/full.jpg"}
                      }
                    }
                  ]
                }
              }
            }
            """.trimIndent(),
        )

        val item = TdlibMessageMapper.toMediaItem(message)!!

        assertEquals(2, item.tdlibFileId)
        assertEquals("full-remote", item.remoteUniqueId)
        assertEquals("full-remote-file", item.remoteFileId)
        assertEquals("/tmp/full.jpg", item.localPath)
        assertEquals(DownloadState.DOWNLOADED, item.downloadState)
        assertEquals(1, item.thumbnailFileId)
        assertEquals("small-remote", item.thumbnailRemoteUniqueId)
        assertEquals("small-remote-file", item.thumbnailRemoteFileId)
        assertEquals(160, item.thumbnailWidth)
        assertEquals("bWluaQ==", item.minithumbnail)
        assertEquals(20, item.minithumbnailWidth)
        assertTrue(item.isCompressedPhoto)
        assertTrue(hasPersistentGalleryIdentity(item))
        assertFalse(hasPersistentGalleryIdentity(item.copy(remoteUniqueId = "")))
        assertFalse(hasPersistentGalleryIdentity(item.copy(remoteFileId = "")))
        assertFalse(hasPersistentGalleryIdentity(item.copy(thumbnailRemoteUniqueId = "")))
        assertFalse(hasPersistentGalleryIdentity(item.copy(thumbnailRemoteFileId = "")))
        assertTrue(
            hasPersistentGalleryIdentity(
                item.copy(thumbnailFileId = 0, thumbnailRemoteUniqueId = "", thumbnailRemoteFileId = ""),
            ),
        )
        assertFalse(
            hasPersistentGalleryIdentity(item.copy(tdlibFileId = 0, remoteUniqueId = "2")),
        )
        assertTrue(
            hasResolvableGalleryIdentity(item.copy(tdlibFileId = 0, remoteUniqueId = "2")),
        )
        assertFalse(
            hasCompleteGalleryIdentity(item.copy(tdlibFileId = 0, remoteUniqueId = "2")),
        )
        assertTrue(
            hasPersistentGalleryIdentity(item.copy(tdlibFileId = 7, remoteUniqueId = "7")),
        )
        assertFalse(hasPersistentGalleryIdentity(item.copy(tdlibFileId = 0)))
        assertTrue(hasResolvableGalleryIdentity(item.copy(tdlibFileId = 0)))
        assertTrue(hasCompleteGalleryIdentity(item))
        assertFalse(hasCompleteGalleryIdentity(item.copy(tdlibFileId = 0)))
        assertFalse(
            hasCompleteGalleryIdentity(item.copy(thumbnailFileId = 0)),
        )
        assertTrue(
            hasCompleteGalleryIdentity(
                item.copy(thumbnailFileId = 0, thumbnailRemoteUniqueId = "", thumbnailRemoteFileId = ""),
            ),
        )
    }

    @Test
    fun `URL-only identities remain identifiable but are not persistable download state`() {
        val message = JSONObject(
            """
            {
              "chat_id": -100123,
              "id": 42,
              "content": {
                "@type": "messagePhoto",
                "photo": {
                  "sizes": [
                    {
                      "width": 100,
                      "height": 100,
                      "photo": {
                        "id": 1,
                        "remote": {
                          "id": "https://example.test/photo.jpg",
                          "unique_id": "full-unique"
                        }
                      }
                    }
                  ]
                }
              }
            }
            """.trimIndent(),
        )
        val item = TdlibMessageMapper.toMediaItem(message)!!

        assertTrue(hasPersistentGalleryIdentity(item))
        assertFalse(hasResolvableGalleryIdentity(item.copy(tdlibFileId = 0)))
        assertFalse(hasCompleteGalleryIdentity(item))
        assertFalse(
            hasCompleteGalleryIdentity(
                item.copy(remoteFileId = "remote-file", thumbnailRemoteFileId = "https://example.test/thumb.jpg"),
            ),
        )
    }

    @Test
    fun `image document maps its thumbnail object separately from the document`() {
        val message = JSONObject(
            """
            {
              "chat_id": -100123,
              "id": 43,
              "date": 1767225600,
              "content": {
                "@type": "messageDocument",
                "document": {
                  "mime_type": "image/png",
                  "file_name": "original.png",
                  "minithumbnail": {"width": 20, "height": 10, "data": "bWluaQ=="},
                  "thumbnail": {
                    "width": 320,
                    "height": 200,
                    "file": {
                      "id": 5,
                      "remote": {"id": "thumb-remote-file", "unique_id": "thumb-remote"},
                      "local": {"is_downloading_completed": true, "path": "/tmp/thumb.png"}
                    }
                  },
                  "document": {
                    "id": 6,
                    "remote": {"id": "document-remote-file", "unique_id": "document-remote"},
                    "local": {"is_downloading_completed": false}
                  }
                }
              }
            }
            """.trimIndent(),
        )

        val item = TdlibMessageMapper.toMediaItem(message)!!

        assertEquals(6, item.tdlibFileId)
        assertEquals(5, item.thumbnailFileId)
        assertEquals("/tmp/thumb.png", item.thumbnailPath)
        assertEquals(DownloadState.DOWNLOADED, item.thumbnailDownloadState)
        assertEquals(DownloadState.NOT_DOWNLOADED, item.downloadState)
        assertEquals(320, item.thumbnailWidth)
        assertEquals(200, item.thumbnailHeight)
        assertEquals("original.png", item.fileName)
        assertFalse(item.isCompressedPhoto)
    }

    @Test
    fun `malformed thumbnails are not treated as absent thumbnails`() {
        val missingFile = JSONObject(
            """{"chat_id":-100123,"id":44,"content":{"@type":"messageDocument","document":{"mime_type":"image/png","thumbnail":{},"document":{"id":6,"remote":{"id": "document-remote-file", "unique_id":"document-remote"}}}}}""",
        )
        val blankRemote = JSONObject(
            """{"chat_id":-100123,"id":45,"content":{"@type":"messageDocument","document":{"mime_type":"image/png","thumbnail":{"file":{"id":5,"remote":{"id": "blank-file", "unique_id":""}}},"document":{"id":6,"remote":{"id": "document-remote-file", "unique_id":"document-remote"}}}}}""",
        )

        assertNull(TdlibMessageMapper.toMediaItem(missingFile))
        val unknownUnique = TdlibMessageMapper.toMediaItem(blankRemote)!!
        assertEquals("", unknownUnique.thumbnailRemoteUniqueId)
        assertEquals("blank-file", unknownUnique.thumbnailRemoteFileId)
        assertTrue(hasResolvableGalleryIdentity(unknownUnique))
        assertFalse(hasCompleteGalleryIdentity(unknownUnique))
        assertTrue(isGalleryMessage(missingFile))
        assertFalse(isKnownNonGalleryMessage(missingFile))
    }

    @Test
    fun `missing and null document thumbnails are valid absent variants`() {
        val nullThumbnail = JSONObject(
            """{"chat_id":-100123,"id":48,"content":{"@type":"messageDocument","document":{"mime_type":"image/png","thumbnail":null,"document":{"id":6,"remote":{"id": "document-remote-file", "unique_id":"document-remote"}}}}}""",
        )
        val omittedThumbnail = JSONObject(
            """{"chat_id":-100123,"id":49,"content":{"@type":"messageDocument","document":{"mime_type":"image/png","document":{"id":6,"remote":{"id": "document-remote-file", "unique_id":"document-remote"}}}}}""",
        )

        listOf(nullThumbnail, omittedThumbnail).forEach { message ->
            val item = TdlibMessageMapper.toMediaItem(message)!!
            assertEquals(0, item.thumbnailFileId)
            assertEquals("", item.thumbnailRemoteUniqueId)
            assertTrue(hasCompleteGalleryIdentity(item))
        }
    }

    @Test
    fun `malformed selected photo variants are unmappable`() {
        val missingFullRemote = JSONObject(
            """
            {"chat_id":-100123,"id":46,"content":{"@type":"messagePhoto","photo":{"sizes":[
              {"width":160,"height":160,"photo":{"id":1,"remote":{"id": "small-remote-file", "unique_id":"small-remote"}}},
              {"width":1280,"height":720,"photo":{"id":2,"remote":{"id": "bad-file", "unique_id":" bad "}}}
            ]}}}
            """.trimIndent(),
        )
        val missingThumbnailRemote = JSONObject(
            """
            {"chat_id":-100123,"id":47,"content":{"@type":"messagePhoto","photo":{"sizes":[
              {"width":160,"height":160,"photo":{"id":1,"remote":{"id": "bad-file", "unique_id":" bad "}}},
              {"width":1280,"height":720,"photo":{"id":2,"remote":{"id": "full-remote-file", "unique_id":"full-remote"}}}
            ]}}}
            """.trimIndent(),
        )

        assertNull(TdlibMessageMapper.toMediaItem(missingFullRemote))
        assertNull(TdlibMessageMapper.toMediaItem(missingThumbnailRemote))
    }

    @Test
    fun `unknown remote fields are retained for verified resolution`() {
        val remoteIdOnly = JSONObject(
            """
            {"chat_id":-100123,"id":50,"content":{"@type":"messagePhoto","photo":{"sizes":[
              {"width":160,"height":160,"photo":{"id":1,"remote":{"id":"thumb-remote-file","unique_id":"thumb-remote"}}},
              {"width":1280,"height":720,"photo":{"id":0,"remote":{"id":"full-remote-file","unique_id":""}}}
            ]}}}
            """.trimIndent(),
        )
        val nativeOnly = JSONObject(
            """{"chat_id":-100123,"id":51,"content":{"@type":"messageDocument","document":{"mime_type":"image/png","document":{"id":6,"remote":{"id":"","unique_id":""}}}}}""",
        )

        val partial = TdlibMessageMapper.toMediaItem(remoteIdOnly)!!
        assertEquals(0, partial.tdlibFileId)
        assertEquals("full-remote-file", partial.remoteFileId)
        assertEquals("", partial.remoteUniqueId)
        assertTrue(hasResolvableGalleryIdentity(partial))
        assertFalse(hasCompleteGalleryIdentity(partial))

        val native = TdlibMessageMapper.toMediaItem(nativeOnly)!!
        assertEquals(6, native.tdlibFileId)
        assertEquals("", native.remoteFileId)
        assertEquals("", native.remoteUniqueId)
        assertTrue(hasResolvableGalleryIdentity(native))
        assertFalse(hasCompleteGalleryIdentity(native))
    }

    @Test
    fun `message arrays never silently drop malformed entries`() {
        val messages = JSONArray()
            .put(JSONObject("{\"id\":1}"))
            .put(JSONObject.NULL)

        assertTrue(
            runCatching { messages.messages() }.exceptionOrNull()
                is IllegalArgumentException,
        )
    }

    @Test
    fun `unknown content is protected from non media cleanup`() {
        val unknown = JSONObject("""{"content":{"@type":"messageFutureMedia"}}""")
        assertFalse(isGalleryMessage(unknown))
        assertFalse(isKnownNonGalleryMessage(unknown))

        val text = JSONObject("""{"content":{"@type":"messageText"}}""")
        assertTrue(isKnownNonGalleryMessage(text))
        assertFalse(isGalleryMessage(text))

        val malformedDocument = JSONObject("""{"content":{"@type":"messageDocument"}}""")
        assertFalse(isGalleryMessage(malformedDocument))
        assertFalse(isKnownNonGalleryMessage(malformedDocument))

        val pdf = JSONObject(
            """{"content":{"@type":"messageDocument","document":{"mime_type":"application/pdf"}}}""",
        )
        assertTrue(isKnownNonGalleryMessage(pdf))
        assertFalse(isGalleryMessage(pdf))

        val uppercaseImage = JSONObject(
            """{"content":{"@type":"messageDocument","document":{"mime_type":"IMAGE/PNG"}}}""",
        )
        assertTrue(isGalleryMessage(uppercaseImage))
        assertFalse(isKnownNonGalleryMessage(uppercaseImage))
    }

    @Test
    fun `channel history includes native videos and video documents`() {
        assertEquals(
            listOf(PHOTO_FILTER, DOCUMENT_FILTER, VIDEO_FILTER),
            CHANNEL_HISTORY_FILTERS,
        )
        assertEquals("searchMessagesFilterVideo", VIDEO_FILTER)
    }

    @Test
    fun `message video maps file metadata thumbnail miniature and caption`() {
        val message = JSONObject(
            """
            {
              "chat_id": -100123,
              "id": 52,
              "date": 1767225600,
              "content": {
                "@type": "messageVideo",
                "caption": {"text": "A channel video"},
                "video": {
                  "duration": 93,
                  "width": 1920,
                  "height": 1080,
                  "file_name": "channel.mp4",
                  "mime_type": "VIDEO/MP4",
                  "supports_streaming": true,
                  "minithumbnail": {"width": 20, "height": 12, "data": "bWluaQ=="},
                  "thumbnail": {
                    "width": 320,
                    "height": 180,
                    "file": {
                      "id": 8,
                      "size": 2000,
                      "remote": {"id": "video-thumb-remote", "unique_id": "video-thumb-unique"},
                      "local": {"is_downloading_completed": true, "path": "/tmp/video-thumb.jpg"}
                    }
                  },
                  "video": {
                    "id": 9,
                    "size": 123456,
                    "remote": {"id": "video-remote", "unique_id": "video-unique"},
                    "local": {"is_downloading_completed": true, "path": "/tmp/channel.mp4"}
                  }
                }
              }
            }
            """.trimIndent(),
        )

        val item = TdlibMessageMapper.toMediaItem(message)!!

        assertEquals(com.mygallery.core.domain.MediaKind.VIDEO, item.kind)
        assertEquals(93L, item.duration)
        assertTrue(item.supportsStreaming)
        assertEquals(1920, item.width)
        assertEquals(1080, item.height)
        assertEquals("video/mp4", item.mimeType)
        assertEquals("channel.mp4", item.fileName)
        assertEquals(123456L, item.byteCount)
        assertEquals("A channel video", item.caption)
        assertEquals("bWluaQ==", item.minithumbnail)
        assertEquals(20, item.minithumbnailWidth)
        assertEquals(12, item.minithumbnailHeight)
        assertEquals(8, item.thumbnailFileId)
        assertEquals("video-thumb-unique", item.thumbnailRemoteUniqueId)
        assertEquals("video-thumb-remote", item.thumbnailRemoteFileId)
        assertEquals("/tmp/video-thumb.jpg", item.thumbnailPath)
        assertEquals(320, item.thumbnailWidth)
        assertEquals(180, item.thumbnailHeight)
        assertEquals(9, item.tdlibFileId)
        assertEquals("video-unique", item.remoteUniqueId)
        assertEquals("video-remote", item.remoteFileId)
        assertEquals("/tmp/channel.mp4", item.localPath)
        assertFalse(item.isCompressedPhoto)
        assertTrue(hasCompleteGalleryIdentity(item))
        assertTrue(isGalleryMessage(message))
        assertFalse(isKnownNonGalleryMessage(message))
    }

    @Test
    fun `video documents are gallery media and retain optional video metadata`() {
        val message = JSONObject(
            """
            {
              "chat_id": -100123,
              "id": 53,
              "content": {
                "@type": "messageDocument",
                "caption": {"text": "Original upload"},
                "document": {
                  "mime_type": "VIDEO/WEBM",
                  "file_name": "original.webm",
                  "duration": 17,
                  "width": 640,
                  "height": 360,
                  "supports_streaming": true,
                  "minithumbnail": {"width": 16, "height": 9, "data": "bWluaQ=="},
                  "thumbnail": {
                    "width": 320,
                    "height": 180,
                    "file": {
                      "id": 10,
                      "remote": {"id": "video-doc-thumb", "unique_id": "video-doc-thumb-unique"}
                    }
                  },
                  "document": {
                    "id": 11,
                    "size": 9876,
                    "remote": {"id": "video-doc-remote", "unique_id": "video-doc-unique"}
                  }
                }
              }
            }
            """.trimIndent(),
        )

        val item = TdlibMessageMapper.toMediaItem(message)!!

        assertEquals(com.mygallery.core.domain.MediaKind.VIDEO, item.kind)
        assertEquals("video/webm", item.mimeType)
        assertEquals(17L, item.duration)
        assertEquals(640, item.width)
        assertEquals(360, item.height)
        assertTrue(item.supportsStreaming)
        assertEquals(9876L, item.byteCount)
        assertEquals("Original upload", item.caption)
        assertEquals(10, item.thumbnailFileId)
        assertEquals(11, item.tdlibFileId)
        assertTrue(hasCompleteGalleryIdentity(item))
        assertTrue(isGalleryMessage(message))
        assertFalse(isKnownNonGalleryMessage(message))
    }

    @Test
    fun `video payloads are protected while other documents stay non gallery`() {
        val malformedVideo = JSONObject(
            """{"content":{"@type":"messageVideo","video":{}}}""",
        )
        val videoDocument = JSONObject(
            """{"content":{"@type":"messageDocument","document":{"mime_type":"video/mp4"}}}""",
        )
        val pdf = JSONObject(
            """{"content":{"@type":"messageDocument","document":{"mime_type":"application/pdf"}}}""",
        )
        val videoNote = JSONObject(
            """{"content":{"@type":"messageVideoNote"}}""",
        )

        assertNull(TdlibMessageMapper.toMediaItem(malformedVideo))
        assertTrue(isGalleryMessage(malformedVideo))
        assertFalse(isKnownNonGalleryMessage(malformedVideo))
        assertTrue(isGalleryMessage(videoDocument))
        assertFalse(isKnownNonGalleryMessage(videoDocument))
        assertFalse(isGalleryMessage(pdf))
        assertTrue(isKnownNonGalleryMessage(pdf))
        assertFalse(isGalleryMessage(videoNote))
        assertTrue(isKnownNonGalleryMessage(videoNote))
    }
}
