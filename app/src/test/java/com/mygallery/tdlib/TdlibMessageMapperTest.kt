package com.mygallery.tdlib

import com.mygallery.core.domain.DownloadState
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
                        "remote": {"unique_id": "small-remote"},
                        "local": {"is_downloading_completed": false}
                      }
                    },
                    {
                      "width": 1280,
                      "height": 720,
                      "photo": {
                        "id": 2,
                        "size": 1000,
                        "remote": {"unique_id": "full-remote"},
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
        assertEquals("full-remote", item.remoteFileId)
        assertEquals("/tmp/full.jpg", item.localPath)
        assertEquals(DownloadState.DOWNLOADED, item.downloadState)
        assertEquals(1, item.thumbnailFileId)
        assertEquals("small-remote", item.thumbnailRemoteFileId)
        assertEquals(160, item.thumbnailWidth)
        assertEquals("bWluaQ==", item.minithumbnail)
        assertEquals(20, item.minithumbnailWidth)
        assertTrue(item.isCompressedPhoto)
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
                      "remote": {"unique_id": "thumb-remote"},
                      "local": {"is_downloading_completed": true, "path": "/tmp/thumb.png"}
                    }
                  },
                  "document": {
                    "id": 6,
                    "remote": {"unique_id": "document-remote"},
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
}
