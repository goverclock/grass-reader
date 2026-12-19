import io
import json
from pathlib import Path
import tarfile
import tempfile
import unittest
import task_store as store

class StoreTest(unittest.TestCase):
    def setUp(self):
        parent=Path(__file__).resolve().parents[2]/'work/collector-migration'
        parent.mkdir(parents=True,exist_ok=True)
        self.temp=tempfile.TemporaryDirectory(dir=parent)
        self.root=Path(self.temp.name).resolve()
        assert self.root.is_relative_to(parent.resolve())
    def tearDown(self):self.temp.cleanup()
    def fixture(self):
        output=self.root/'outputs/run';output.mkdir(parents=True)
        content=b'fixture media';sha=store.digest(content)
        (output/'media').mkdir();(output/'media'/sha).write_bytes(content)
        batch={'batch_id':'fixture-1','items':[{'platform':'bilibili','source_id':'stable-1','images':[{'sha256':sha}]}],
               'collection_status':{'bilibili':{'status':'partial','coverage_start':'2026-11-11T06:00:00+08:00','coverage_end':'2026-11-11T18:00:00+08:00'}}}
        (output/'prepared.json').write_bytes(store.encoded(batch))
        (output/'prepared.receipt.json').write_bytes(store.encoded({'batch_id':'fixture-1','state':'committed'}))
        (output/'thread-archives.json').write_bytes(store.encoded({'123':{'source_id':'thread:123','collected_at':'2026-11-11T18:00:00+08:00','images':[{'local_path':'media/'+sha}]}}))
        return output.parent
    def test_ingest_is_idempotent_and_preserves_receipts_and_thread_media(self):
        outputs=self.fixture();root=self.root/'store'
        result=store.ingest(root,outputs);first=store.manifest(root,False)
        store.ingest(root,outputs);second=store.manifest(root,False)
        self.assertEqual(first['snapshot_id'],second['snapshot_id'])
        self.assertEqual(1,result['confirmed_batches']);self.assertEqual([],result['media_failures'])
        index=json.loads((root/'state/index.json').read_text());archive=json.loads((root/index['threads']['123']['path']).read_text())
        self.assertTrue(archive['images'][0]['local_path'].startswith('state/media/'))
    def test_export_and_receive_keep_original_state_and_transfer_only_selected_files(self):
        source=self.root/'source';destination=self.root/'destination'
        source.mkdir();destination.mkdir()
        a=store.put(source,'state/media/'+store.digest(b'a'),b'a')
        b=store.put(source,'state/media/'+store.digest(b'b'),b'b')
        store.put(destination,a,b'a')
        selected={b:store.manifest(source)['files'][b]};stream=io.BytesIO()
        store.export_files(source,{'files':selected},stream);stream.seek(0)
        self.assertEqual([b],store.receive_files(destination,stream))
        self.assertTrue((destination/a).is_file());self.assertTrue((destination/b).is_file())
    def test_unsafe_or_tampered_tar_does_not_publish_even_valid_earlier_members(self):
        root=self.root/'store';root.mkdir()
        for bad_name,content in [('../outside',b'x'),('state/media/'+'0'*64,b'x')]:
            stream=io.BytesIO()
            with tarfile.open(fileobj=stream,mode='w') as archive:
                for name,data in [('state/media/'+store.digest(b'ok'),b'ok'),(bad_name,content)]:
                    header=tarfile.TarInfo(name);header.size=len(data);archive.addfile(header,io.BytesIO(data))
            stream.seek(0)
            with self.assertRaises(ValueError):store.receive_files(root,stream)
            self.assertFalse((root/'state').exists())
    def test_begin_freezes_rules_and_window_on_resume(self):
        root=self.root/'store';root.mkdir()
        for name in ['rules.md','config.json','START.md']:(root/name).write_text('initial')
        (root/'cache-manifest.json').write_bytes(store.encoded(store.manifest(root)))
        run=self.root/'run';first=store.begin(root,run,'2026-11-11T18:00:00+08:00')
        (root/'rules.md').write_text('new rules for next run')
        self.assertEqual(first,store.begin(root,run,'2026-11-11T18:00:00+08:00'))
        self.assertEqual('initial',(run/'rules.md').read_text())
        with self.assertRaises(ValueError):store.begin(root,run,'2026-11-12T06:00:00+08:00')
    def test_controls_are_excluded_from_state_push_and_private_git_is_never_exported(self):
        root=self.root/'store';root.mkdir();(root/'rules.md').write_text('private rules')
        (root/'.git').mkdir();(root/'.git/config').write_text('private metadata')
        self.assertEqual({},store.manifest(root,False)['files'])
        self.assertEqual(['rules.md'],list(store.manifest(root)['files']))
    def test_superseded_unpublished_batch_does_not_become_pending_again(self):
        outputs=self.fixture();(outputs/'run/superseded-batch.json').write_bytes(store.encoded({'batch_id':'fixture-1'}))
        result=store.ingest(self.root/'store',outputs)
        self.assertEqual(0,result['batches'])

    def test_large_recovery_is_split_into_bounded_batches_without_dropping_files(self):
        entries={str(n):{'size':store.FILE_LIMIT} for n in range(35)}
        groups=list(store.transfer_groups(entries))
        self.assertEqual(3,len(groups))
        self.assertEqual(set(entries),{name for group in groups for name in group})
        self.assertTrue(all(sum(v['size'] for v in group.values())<=store.LIMIT for group in groups))
        self.assertEqual([],list(store.transfer_groups({})))

if __name__=='__main__':unittest.main()
