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
}
