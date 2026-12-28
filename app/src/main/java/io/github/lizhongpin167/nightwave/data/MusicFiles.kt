package io.github.lizhongpin167.nightwave.data

import androidx.core.net.toUri
import androidx.core.content.edit
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract as Docs
import java.io.File
import java.io.IOException

internal object MusicFiles {
    const val folder="Music/NightWave"
    const val authority="com.android.externalstorage.documents"
    private val recording=Regex("""(?i)(录音|通话记录|语音消息|语音备忘录|微信语音|录音机|(^|[/ _.-])(recordings?|recorders?|sound[ _-]?record(er|ings?)?|call[ _-]?rec(ord(ings?|er)?)?|voice[ _-]?(notes?|messages?|recorder|memos?|recordings?)|voicemail|ringtones|notifications|alarms|micromsg|audiorecord)([/ _.-]|$))""")
    fun excluded(path:String)=recording.containsMatchIn(path)
    private fun prefs(c:Context)=c.getSharedPreferences("music_tree",0)
    fun tree(c:Context)=prefs(c).getString("tree",null)?.let(Uri::parse)
    fun grant(c:Context,u:Uri) {
        require(u.authority==authority && Docs.getTreeDocumentId(u)=="primary:$folder"){"请选择内部存储的 Music/NightWave 文件夹"}
        c.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        prefs(c).edit { putString("tree",u.toString()) }
    }
    fun readable(c:Context,path:String):Boolean {
        if(path.isBlank()) return false
        if(!path.startsWith("content://"))return File(path).isFile
        return runCatching{c.contentResolver.openFileDescriptor(path.toUri(),"r")?.use{true}==true}.getOrDefault(false)
    }
    fun safe(s:String)=s.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""),"_").trim(' ','.').take(48).ifEmpty{"未知"}
    private fun directory(c:Context,parent:Uri,name:String):Uri {
        val r=c.contentResolver
        val id=Docs.getDocumentId(parent)
        val children=Docs.buildChildDocumentsUriUsingTree(parent,id)
        r.query(children,arrayOf(Docs.Document.COLUMN_DOCUMENT_ID),null,null,null)?.use {
            while(it.moveToNext())if(it.getString(0)=="$id/$name")return Docs.buildDocumentUriUsingTree(parent,it.getString(0))
        }
        return Docs.createDocument(r,parent,Docs.Document.MIME_TYPE_DIR,name)?:throw IOException("目录创建失败")
    }
    @Synchronized fun publish(c:Context,t:Track,input:File):String {
        val tree=tree(c)?:throw IOException("请先授权 Music/NightWave")
        val root=Docs.buildDocumentUriUsingTree(tree,Docs.getTreeDocumentId(tree))
        val dir=directory(c,directory(c,root,safe(t.artist)),safe(t.album))
        // Reserve a common stem for all files, even when a previous copy already exists.
        val stem=safe(t.title)+" - "+safe(t.id.take(8))
        val children=Docs.buildChildDocumentsUriUsingTree(dir,Docs.getDocumentId(dir))
        val used=mutableSetOf<String>()
        c.contentResolver.query(children,arrayOf(Docs.Document.COLUMN_DISPLAY_NAME),null,null,null)?.use {
            while(it.moveToNext()) used.add(it.getString(0).orEmpty().substringBeforeLast('.').lowercase())
        } ?: throw IOException("无法读取下载目录")
        var base=stem
        var index=1
        while(base.lowercase() in used) base="$stem (${index++})"
        val ext=listOf(t.fileName.substringAfterLast('.',""),t.path.substringBefore('?').substringAfterLast('.',""),t.format)
            .map{it.lowercase()}.firstOrNull{it in setOf("flac","mp3","aac","ogg","opus","wav","m4a","alac","ape","aiff","wma","dsf","dff","wv","m4b","mp4","aif","mka","oga")} ?: "audio"
        val r=c.contentResolver
        val created=mutableListOf<Uri>()
        fun write(name:String,type:String,block:(java.io.OutputStream)->Unit):Uri {
            val u=Docs.createDocument(r,dir,type,name)?:throw IOException("文件创建失败")
            created.add(u)
            (r.openOutputStream(u)?:throw IOException("写入失败")).use(block)
            return u
        }
        val separate=prefs(c).getBoolean("sidecars",false)
        val art=File(t.cover).takeIf { it.isFile && it.canonicalPath.startsWith(c.filesDir.canonicalPath+"/") }
        val opts=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
        if(art!=null) android.graphics.BitmapFactory.decodeFile(art.path,opts)
        val mime=android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?:"application/octet-stream"
        val audio=if(separate) input else AudioTags.prepare(c.cacheDir,input,ext,t,art,opts.outMimeType)
        try {
            if(separate) {
                if(t.lyrics.isNotBlank())write("$base.lrc","application/octet-stream"){it.write(t.lyrics.toByteArray())}
                if(art!=null)opts.outMimeType?.let { type ->
                    val suffix=android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(type)?:"jpg"
                    write("$base.$suffix",type){out->art.inputStream().use{it.copyTo(out)}}
                }
            }
            val u=write("$base.$ext",mime){out->audio.inputStream().use{it.copyTo(out)}}
            check(r.openFileDescriptor(u,"r")?.use{it.statSize}==audio.length())
            return u.toString()
        } catch(e:Exception) {
            created.forEach{runCatching{Docs.deleteDocument(r,it)}}
            throw e
        } finally { if(!separate)audio.delete() }
    }
    fun remove(c:Context,path:String) {
        if(!path.startsWith("content://"))return
        val u=path.toUri()
        require(u.authority==authority && Docs.getDocumentId(u).startsWith("primary:$folder/"))
        if(!Docs.deleteDocument(c.contentResolver,u)) throw IOException("无法删除下载文件")
    }
}
