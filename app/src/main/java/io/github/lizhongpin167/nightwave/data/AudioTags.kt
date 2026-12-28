package io.github.lizhongpin167.nightwave.data

import android.os.ParcelFileDescriptor
import com.kyant.taglib.Picture
import com.kyant.taglib.TagLib
import java.io.File
import java.io.IOException

// TagLib owns each detached descriptor. Never let the native writer touch the resume file.
internal object AudioTags {
    class Unwritable : IOException("此格式无法写入标签，请开启单独保存歌词和封面")
    fun prepare(dir:File, raw:File, extension:String, track:Track, art:File?, mime:String?):File {
        val output=File.createTempFile("tags-",".$extension",dir)
        fun fd()=ParcelFileDescriptor.open(output,ParcelFileDescriptor.MODE_READ_WRITE).detachFd()
        try {
            raw.copyTo(output,overwrite=true)
            val original=TagLib.getMetadata(fd(),true) ?: throw Unwritable()
            val map=original.propertyMap
            val extra=mapOf("TITLE" to track.title,"ARTIST" to track.artist,"ALBUM" to track.album,
                "ALBUMARTIST" to track.albumArtist,"LYRICS" to track.lyrics)
            var changed=false
            for((key,value) in extra) {
                if(MetadataCache.known(value) && (map[key].isNullOrEmpty() || key=="LYRICS" && !map[key]!!.contains(value))) {
                    map[key]=arrayOf(value)
                    changed=true
                }
            }
            if(changed && !TagLib.savePropertyMap(fd(),map)) throw Unwritable()
            val hasArt=art!=null && mime!=null
            if(hasArt && original.pictures.isEmpty()) {
                val picture=Picture(art!!.readBytes(),"Front Cover","Front Cover",mime!!)
                if(!TagLib.savePictures(fd(),arrayOf(picture))) throw Unwritable()
            }
            val check=TagLib.getMetadata(fd(),true) ?: throw Unwritable()
            if((hasArt || original.pictures.isNotEmpty()) && check.pictures.isEmpty()) throw Unwritable()
            if(track.lyrics.isNotBlank() && check.propertyMap["LYRICS"]?.any{it.replace("\r","")==track.lyrics.replace("\r","")}!=true) throw Unwritable()
            return output
        } catch(e:Throwable) {
            output.delete()
            throw e
        }
    }
}
