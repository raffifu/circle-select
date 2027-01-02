package app.circleselect.core.search

/**
 * A small page that sends an image to an engine's own upload form and lands on its
 * results. It is loaded with the engine's address as its origin, so the upload is the
 * same as one made on the engine's site in a browser. The image goes to that engine
 * only. If the upload fails, the page says so and offers Try again.
 */
object ImageUpload {
    /**
     * [jpegBase64] is the image as JPEG in plain base64. [language] is a language tag
     * such as "en". [sending] and [failed] are the words shown while sending and after
     * a failure; [retry] labels the button.
     */
    fun page(engine: ImageEngine, jpegBase64: String, language: String, sending: String, failed: String, retry: String): String {
        require(jpegBase64.all { it.isLetterOrDigit() || it == '+' || it == '/' || it == '=' }) { "not base64" }
        val lang = language.filter { it.isLetterOrDigit() || it == '-' }.ifEmpty { "en" }
        val body = when (engine) {
            ImageEngine.BING -> """
                var f = form('https://www.bing.com/images/search?view=detailv2&iss=sbiupload&FORM=SBIIDP');
                field(f, 'cbir', 'sbi');
                field(f, 'imageBin', IMG);
                f.submit();
            """
            ImageEngine.LENS -> """
                var file = jpegFile();
                var dims = await size(file);
                var f = form('https://lens.google.com/v3/upload?hl=$lang&re=df&st=' + Date.now() + '&ep=gsbubb');
                var input = document.createElement('input');
                input.type = 'file'; input.name = 'encoded_image'; input.style.display = 'none';
                f.appendChild(input);
                var dt = new DataTransfer(); dt.items.add(file); input.files = dt.files;
                field(f, 'processed_image_dimensions', dims);
                f.submit();
            """
            ImageEngine.YANDEX -> """
                var r = await fetch('https://yandex.com/images-apphost/image-download?cbird=111&images_avatars_size=preview&images_avatars_namespace=images-cbir',
                    { method: 'POST', body: jpegFile() });
                if (!r.ok) throw new Error('HTTP ' + r.status);
                var j = await r.json();
                var path = j && j.sizes && j.sizes.orig && j.sizes.orig.path;
                if (!path || !j.cbir_id) throw new Error('unexpected answer');
                location.replace('https://yandex.com/images/search?rpt=imageview&url=' + encodeURIComponent(path) +
                    '&cbir_id=' + encodeURIComponent(j.cbir_id) + '&cbir_page=search-by-image');
            """
            ImageEngine.TINEYE -> """
                var fd = new FormData(); fd.append('image', jpegFile());
                var r = await fetch('https://tineye.com/api/v1/result_json/?sort=score&order=desc',
                    { method: 'POST', body: fd, credentials: 'include' });
                if (!r.ok) throw new Error('HTTP ' + r.status);
                var j = await r.json();
                if (!j.query_hash) throw new Error('unexpected answer');
                location.replace('https://tineye.com/search/' + j.query_hash + '?sort=score&order=desc');
            """
        }.trimIndent()
        return """
<!DOCTYPE html>
<html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<style>
body{margin:0;height:100vh;display:flex;align-items:center;justify-content:center;font-family:sans-serif;background:#fff;color:#333}
.box{text-align:center;padding:24px}#err{color:#b3261e;margin-top:12px}#retry{display:none;margin-top:12px;padding:8px 18px;font-size:15px}
</style></head><body><div class="box"><div id="msg">${esc(sending)}</div><div id="err"></div><button id="retry" onclick="run()">${esc(retry)}</button></div>
<script>
var IMG = "$jpegBase64";
function bytes(){ var b = atob(IMG), a = new Uint8Array(b.length); for (var i = 0; i < b.length; i++) a[i] = b.charCodeAt(i); return a; }
function jpegFile(){ return new File([bytes()], 'image.jpg', { type: 'image/jpeg' }); }
function form(action){ var f = document.createElement('form'); f.method = 'POST'; f.enctype = 'multipart/form-data'; f.action = action; document.body.appendChild(f); return f; }
function field(f, name, value){ var i = document.createElement('input'); i.type = 'hidden'; i.name = name; i.value = value; f.appendChild(i); }
function size(file){ return new Promise(function(res){ var im = new Image(); im.onload = function(){ res(im.naturalWidth + ',' + im.naturalHeight); }; im.onerror = function(){ res('0,0'); }; im.src = URL.createObjectURL(file); }); }
function fail(e){ document.getElementById('err').textContent = ${quote(failed)} + ' ' + (e && e.message ? e.message : e); document.getElementById('retry').style.display = 'inline-block'; }
function run(){ document.getElementById('err').textContent = ''; document.getElementById('retry').style.display = 'none';
  (async function(){
$body
  })().catch(fail); }
run();
</script></body></html>
""".trimStart()
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun quote(s: String): String {
        val b = StringBuilder("\"")
        for (c in s) when {
            c == '"' -> b.append("\\\"")
            c == '\\' -> b.append("\\\\")
            c == '<' -> b.append("\\u003c")
            c.code < 0x20 || c.code > 0x7e -> b.append(String.format("\\u%04x", c.code))
            else -> b.append(c)
        }
        return b.append('"').toString()
    }
}
