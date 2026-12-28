package io.github.lizhongpin167.nightwave.data

/** Reads bounded ID3 USLT and FLAC Vorbis lyric tags without downloading the audio. */
object EmbeddedLyrics {
    fun read(reader: RandomReader): String {
        fun bytes(at:Long,n:Int):ByteArray {
            val b=ByteArray(n);var done=0
            while(done<n) {val count=reader.readAt(at+done,b,done,n-done);if(count<=0)break;done+=count}
            return b.copyOf(done)
        }
        val header=bytes(0,10)
        if(header.size<10)return ""
        if(String(header,0,3,Charsets.ISO_8859_1)=="ID3") {
            val version=header[3].toInt();if(version !in 3..4 || header[5].toInt() and 0xC0 != 0)return ""
            val length=sync(header,6);if(length !in 1..2097152)return ""
            return id3(bytes(10,length),version)
        }
        if(String(header,0,4,Charsets.ISO_8859_1)=="fLaC") {
            var offset=4L
            repeat(64) {
                val h=bytes(offset,4);if(h.size<4)return ""
                val size=((h[1].toInt() and 255) shl 16) or ((h[2].toInt() and 255) shl 8) or (h[3].toInt() and 255)
                if(size>2097152)return ""
                if(h[0].toInt() and 127 == 4)return vorbis(bytes(offset+4,size))
                offset+=4+size;if(h[0].toInt() and 128 != 0)return ""
            }
        }
        return ""
    }
    private fun sync(b:ByteArray,p:Int)=((b[p].toInt() and 127) shl 21) or ((b[p+1].toInt() and 127) shl 14) or ((b[p+2].toInt() and 127) shl 7) or (b[p+3].toInt() and 127)
    fun id3(b:ByteArray,version:Int):String {
        var p=0
        while(p+10<=b.size) {
            val name=String(b,p,4,Charsets.ISO_8859_1)
            val n=if(version==4)sync(b,p+4) else java.nio.ByteBuffer.wrap(b,p+4,4).int
            if(n<=0 || n>b.size-p-10)break
            if(name=="USLT" && n>4 && b[p+9].toInt()==0) {
                val start=p+10;val encoding=b[start].toInt();val wide=encoding==1||encoding==2
                var text=start+4
                while(text<start+n) {
                    if(b[text].toInt()==0 && (!wide || text+1<start+n && b[text+1].toInt()==0)) {text+=if(wide)2 else 1;break}
                    text+=if(wide)2 else 1
                }
                if(text<start+n) return String(b,text,start+n-text,when(encoding){1->Charsets.UTF_16;2->Charsets.UTF_16BE;3->Charsets.UTF_8;else->Charsets.ISO_8859_1}).trimEnd('\u0000')
            }
            p+=10+n
        }
        return ""
    }
    fun vorbis(b: ByteArray): String = vorbisFields(b).let {
        it["LYRICS"] ?: it["UNSYNCEDLYRICS"].orEmpty()
    }

    internal fun vorbisFields(bytes: ByteArray): Map<String, String> {
        val data = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val fields = mutableMapOf<String, String>()
        if (data.remaining() < 4) return fields
        val vendor = data.int
        if (vendor < 0 || vendor > data.remaining() - 4) return fields
        data.position(data.position() + vendor)
        val count = data.int
        if (count !in 0..10000) return fields
        repeat(count) {
            if (data.remaining() < 4) return fields
            val size = data.int
            if (size < 0 || size > data.remaining()) return fields
            val bytes = ByteArray(size).also { data.get(it) }
            val entry = String(bytes, Charsets.UTF_8)
            if ('=' in entry) fields.putIfAbsent(entry.substringBefore('=').uppercase(java.util.Locale.ROOT), entry.substringAfter('='))
        }
        return fields
    }
}
