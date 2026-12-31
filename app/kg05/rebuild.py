"""Compile data services from pinned local checkout. No DEX plugin at runtime."""
from pathlib import Path
import hashlib,sys,os,subprocess,zipfile,json,tempfile,argparse
if not __debug__:
    raise SystemExit('Do not disable input checks with -O or PYTHONOPTIMIZE')
parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('--output',type=Path,help='Write to a NEW jar instead of comparing the bundled classes')
args=parser.parse_args()
out=Path(__file__).resolve().parent
ref=Path(os.environ['MUSICONE_DIR']).resolve()
def sha(f):return hashlib.sha256(f.read_bytes()).hexdigest()
def git(*args):return subprocess.check_output(['git','-C',str(ref),*args]).decode().strip()
rev=git('rev-parse','HEAD')
assert rev=='aaac6059fa8ba79783254f6f4959a0df2c173ec8'
assert not git('status','--porcelain','--','source-packs/kugou','接入文档','LICENSE')
source=ref/'source-packs/kugou/src/main/java/com/musicone/source/kugou'
sdk=ref/'接入文档/source-sdk.aar'
assert sha(sdk)=='5559f38e061fefe2e5d130accc99e9fcd87f8e521bae06ab014b6d37c7da1075'
with zipfile.ZipFile(sdk) as z:assert (out/'source-sdk.jar').read_bytes()==z.read('classes.jar')
scratch=tempfile.TemporaryDirectory(prefix='nw-kg-')
tmp=Path(scratch.name).resolve()
os.environ['TMP']=os.environ['TEMP']=str(tmp)
cache=Path(os.environ.get('GRADLE_USER_HOME',Path.home()/'.gradle'))/'caches/modules-2/files-2.1'
java=Path(os.environ['JAVA_HOME'])/'bin'/('java.exe' if os.name=='nt' else 'java')
android=Path(os.environ['ANDROID_HOME'])/'platforms/android-36/android.jar'
def dep(path):return str(next(f for f in (cache/path).rglob('*.jar') if '-sources' not in f.name and '-javadoc' not in f.name))
stdlib=dep('org.jetbrains.kotlin/kotlin-stdlib/2.2.21')
compiler=[dep('org.jetbrains.kotlin/'+x+'/2.2.21') for x in ['kotlin-compiler-embeddable','kotlin-daemon-embeddable','kotlin-script-runtime']]
compiler+=[stdlib,dep('org.jetbrains.kotlin/kotlin-reflect/1.6.10'),dep('org.jetbrains/annotations/13.0'),dep('org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/1.8.0')]
cp=[stdlib,dep('org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/1.9.0'),str(android),str(out/'source-sdk.jar')]
excluded={'KugouSourcePlayback','KugouSourceRadio','KugouSourceDiscovery','KugouSourceEntities','KugouSourceSearch','KugouListeningReporter','KugouRecentReporter','KugouListeningClient','KugouListeningCscc','KugouHomeActions','KugouHomeController','KugouHomeState','KugouSimilarShelfController','KugouPageNavigation'}
excluded.difference_update({'KugouSourcePlayback','KugouListeningReporter','KugouRecentReporter','KugouListeningClient','KugouListeningCscc','KugouSourceEntities','KugouSourceDiscovery','KugouSourceSearch','KugouSourceRadio'})
files=[p for p in sorted(source.glob('*.kt')) if p.stem not in excluded and not any(s in p.read_text('utf-8') for s in ('import androidx.compose','import com.musicone.source.loginui'))]
files=[p for p in files if p.stem not in {'KugouHomeArtworkPreparation','KugouHomeSnapshotStore','KugouRecentOpenRequest'}]
inputs={p.name:sha(p) for p in files}
assert inputs==json.loads((out/'inputs.json').read_text('utf8'))['files']
# Overlay pinned sources in a private temporary directory. Do not edit the checkout.
def overlay(name, edits):
    old=source/name
    edited=old.read_text('utf8')
    for key, replacement in edits:
        assert edited.count(key)==1, (name,key)
        edited=edited.replace(key,replacement)
    dest=tmp/name
    dest.write_text(edited,encoding='utf8')
    files[files.index(old)]=dest
overlay('KugouCollectionClient.kt', [
    # Use the pinned MusicOne V7 request verbatim. Guard partial responses only.
    ('            data.requiredInfo().map { it to data.optLong("total_ver") }',
     '''            val info = data.requiredInfo()
            if (page == 1 && info.isEmpty() && data.optInt("count", 0) > 0)
                throw PlatformApiException("Incomplete cloud directory")
            info.map { it to data.optLong("total_ver") }'''),
    ('        return rows.mapNotNull { (item, version) -> kugouManagedCollection(item, version, session.userId) }',
     '''        return rows.map { (item, version) ->
            kugouManagedCollection(item, version, session.userId)
                ?: throw PlatformApiException("Missing collection identity")
        }.also { mapped ->
            if (mapped.distinctBy { it.listId }.size != mapped.size)
                throw PlatformApiException("Duplicate collection identity")
        }''')
])
overlay('PlatformHttp.kt', [
    ('            connection.requestMethod = method\n            connection.connectTimeout = connectTimeoutMs',
     '''            Kg19Directory.checkRequest(url)
            connection.requestMethod = method
            connection.connectTimeout = connectTimeoutMs'''),
    ('            if (status !in 200..399) throw PlatformApiException',
     '''            if (Kg19Directory.diagnostics) when (url.substringBefore('?')) {
                "https://gateway.kugou.com/v7/get_all_list" -> Kg19Directory.observe("v7", status, bytes)
                "https://gateway.kugou.com/v3/get_my_info" -> Kg19Directory.observe("profile", status, bytes)
                "https://gateway.kugou.com/v4/get_list_all_file" -> Kg19Directory.note("directory detail_requested")
            }
            if (status !in 200..399) throw PlatformApiException''')
])
overlay('KugouCollectionService.kt',[
    ('            val lists = when (section) {',
     '''            SourcePage(projectSection(section, library, captured), null)
        }

    // One checked directory and one account generation for all four sections.
    // NightWave paints its own cached summary first. Revalidate in the background,
    // but wait for the actual response here so stale data cannot be logged as fresh.
    suspend fun shelfSnapshot(force: Boolean): Map<SourceLibrarySection, Result<List<SourceCollection>>> =
        state().request { captured ->
            val owner = captured.cookie.requiredKugouSession().userId
            val guard = beforeWrite(captured)
            val snapshot = directory.refreshed(owner, captured.generation,
                if (force) 0L else DIRECTORY_VERIFY_WINDOW_MS, guard) {
                Kg19Directory.note("directory fetch=v7")
                client.library(captured.cookie, guard)
            }
            Kg19Directory.note("directory validated=" + snapshot.size)
            kugouLibrarySections.associateWith { section ->
                guard()
                runCatchingCancellable { projectSection(section, snapshot, captured) }
            }
        }

    private fun projectSection(section: SourceLibrarySection, library: List<KugouManagedCollection>,
                               captured: KugouAccountRequest): List<SourceCollection> {
            val owner = captured.cookie.requiredKugouSession().userId
            val lists = when (section) {'''),
    ('            SourcePage(lists.map { item ->','            return lists.map { item ->'),
    ('                else withArtwork(item, captured)\n            }, null)',
     '                else withArtwork(item, captured)\n            }'),
    ('                else withArtwork(item, captured)',
     '''                else {
                    // A shelf should not download every track for an optional cover.
                    val base = mapped(item, captured)
                    val local = if (item.created) artwork.read(owner, item) else null
                    if (local == null) base else base.copy(artwork = base.artwork.copy(url = local))
                }'''),
    ('    override suspend fun detail(collection: SourceCollection)',
     '''    suspend fun cachedLikes(item: SourceCollection, vip: Boolean): List<SourceTrackDetails> {
        val captured = state().capture()
        val owner = captured.cookie.requiredKugouSession().userId
        requireAccount(item, captured.cookie)
        val guard = beforeWrite(captured)
        val target = directory.peek(owner, captured.generation, guard)
            ?.singleOrNull { it.playlist.isPlatformFavorites && it.playlist.id == item.stableId }
            ?: return emptyList()
        val local = collectionTracks.peek(owner, captured.generation, target, guard) ?: return emptyList()
        return local.page(target, vip, SourceCursorRequest(limit = 12), guard).items
    }

    override suspend fun detail(collection: SourceCollection)''')
])
# A nullable renewal is reserved for confirmed expiry. Propagate a temporary
# failure instead of committing EXPIRED on network, malformed or stale results.
overlay('KugouPackageState.kt',[
    ('    suspend fun <T> request(block:', '''    val sessionGate = Kg21Gate()

    suspend fun <T> request(block:'''),
    ('            val active = ensureSessionRegisteredDfid(captured)\n            executeWithRefresh(active, allowRefresh = true, block = block)',
     '''            val ticket = sessionGate.enter()
            val active = ensureSessionRegisteredDfid(captured)
            executeOnce(active, ticket, block)'''),
    ('    private suspend fun <T> executeWithRefresh(', '    private suspend fun <T> executeOnce('),
    ('        allowRefresh: Boolean,','        ticket: Long,'),
    ('        } catch (blocked: KugouPlaybackBlocked) {',
     '''        } catch (failure: SourceOperationException) {
            if (failure.code == Kg20Session.CHANGE || failure.code == Kg20Session.PENDING)
                sessionGate.refuse(ticket)
            throw failure
        } catch (blocked: KugouPlaybackBlocked) {'''),
    ('        if (previousAccount != account.userId) clearAccountContentMemory()',
     '''        if (expectedLogin != null || previousAccount != account.userId) sessionGate.confirmed()
        if (previousAccount != account.userId) clearAccountContentMemory()'''),
    ('        if (closed) return@synchronized null\n        // 若另一并发',
     '        if (closed) Kg20Session.pending()\n        // 若另一并发'),
    ('''        if (revision.get() != captured.generation || cookie() != captured.cookie) return@synchronized null
        val refreshResult = runCatchingCancellable { tokenRefresh.refresh(captured.cookie) }.getOrNull()
            ?: return@synchronized null
        val refreshedCookie = refreshResult.refreshedCookie ?: return@synchronized null
        val current = account() ?: return@synchronized null''',
     '''        check(captured)
        val current = account() ?: Kg20Session.pending()
        if (captured.cookie.requiredKugouSession().userId != current.userId) Kg20Session.pending()
        val refreshResult = runCatchingCancellable { tokenRefresh.refresh(captured.cookie) }.getOrNull()
        check(captured)
        val refreshedCookie = Kg20Session.validated(current.userId, refreshResult)
            ?: return@synchronized null'''),
    ('        saved\n    }\n\n    @Synchronized fun beginLogin',
     '        saved ?: Kg20Session.pending()\n    }\n\n    @Synchronized fun beginLogin'),
    ('                val refreshed = tryRefreshSession(captured)\n                if (refreshed != null) {\n                    captured = refreshed',
     '''                val refreshed = try { tryRefreshSession(captured) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { return@launch }
                if (refreshed != null) {
                    captured = refreshed'''),
    ('                    captured = refreshed\n                    checkResult = runCatchingCancellable { membership.verifyAccount(captured.cookie) }.getOrNull()\n                        ?: return@launch',
     '''                    captured = refreshed
                    checkResult = runCatchingCancellable { membership.verifyAccount(captured.cookie) }.getOrNull()
                        ?: return@launch
                    if (checkResult.sessionExpired) return@launch''')
])
# The two rejection paths used to renew and replay the entire operation.
# Do not replay a request. Profile refresh is a separate explicit user action.
state=tmp/'KugouPackageState.kt'
body=state.read_text('utf8')
for branch,tag in [('if (blocked.sessionExpired) {','playback'),('if (apiError.apiCode in KUGOU_AUTH_EXPIRED_CODES) {','request')]:
    assert body.count(branch)==1
    a=body.index(branch)+len(branch)
    b=body.index('\n            }',a)
    assert 'tryRefreshSession(captured)' in body[a:b] and 'markExpired' in body[a:b]
    body=body[:a]+f"""
                check(captured)
                if (sessionGate.refuse(ticket)) Kg20Session.note("stage={tag} paused")
                throw SourceOperationException(Kg20Session.PENDING, "Check account first", false)"""+body[b:]
assert 'executeWithRefresh(' not in body and 'allowRefresh' not in body
state.write_text(body, encoding='utf8')
overlay('KugouSourceAuthentication.kt',[
    ('            owner.save(captured, mergedCookie, updated)',
     """            synchronized(owner) {
                owner.save(captured, mergedCookie, updated)
                owner.sessionGate.confirmed()
            }"""),
    ('                    check = owner.membership.verifyAccount(workingCookie)',
     '''                    check = owner.membership.verifyAccount(workingCookie)
                    if (check.sessionExpired) Kg20Session.pending()''')
])
files+=sorted(out.glob('*.kt'))
product=tmp/'kgdata.jar'
cmd=[str(java),'-Xmx1300m','-Djava.io.tmpdir='+str(tmp),'-cp',os.pathsep.join(compiler),'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler','-no-stdlib','-no-reflect','-module-name','nwkg05','-jvm-target','17','-classpath',os.pathsep.join(cp),'-d',str(product)]+list(map(str,files))
print(subprocess.list2cmdline(cmd),flush=True)
rc=subprocess.run(cmd).returncode
print('compiler exit',rc)
if not rc:
    print('rebuilt data layer sha256',sha(product))
    if args.output:
        with args.output.open('xb') as f: f.write(product.read_bytes())
    else:
        def entries(path):
            with zipfile.ZipFile(path) as z:
                assert len(z.namelist()) == len(set(z.namelist()))
                return {p:hashlib.sha256(z.read(p)).digest() for p in z.namelist()}
        actual,expected=entries(product),entries(out/'kgdata.jar')
        diff=sorted(k for k in actual.keys()|expected.keys() if actual.get(k)!=expected.get(k))
        if diff: raise SystemExit(f'{len(diff)} different entries: {diff[:8]}')
        print('PASS: matching entries',len(actual))
scratch.cleanup()
sys.exit(rc)
