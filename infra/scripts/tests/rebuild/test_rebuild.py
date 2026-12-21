"""외부 호출 없이 시간 경계와 격리 실패 조건을 검증한다."""
import unittest
from unittest.mock import Mock, patch

from exercise_aws import target, upload
from snapshot import choose, inventory, replay, wal_boundary

BASE = "postgres/v1/base/12/20260101T000000Z-abcdefabcdef"
WAL = "postgres/v1/wal/12/000000010000000000000001.gz"


class RebuildTest(unittest.TestCase):
    """모호한 백업이나 다른 서버에 대한 복구를 거부한다."""

    def test_incident_second_excluded(self):
        """장애와 같은 초에 저장된 객체도 제외한다."""
        store = Mock()
        store.request.side_effect = [{"Contents": [
            {"Key": str(i), "LastModified": "2026-01-01T00:00:0" + str(i) + "Z"}
            for i in range(3)]}, {}]
        self.assertEqual({"0": 1767225600}, inventory(store, 1767225601))

    def test_partial_inventory_rejected(self):
        """저장소가 결과를 잘랐으면 최신 백업을 추측하지 않는다."""
        store = Mock()
        store.request.return_value = {"NextToken": "more"}
        with self.assertRaisesRegex(RuntimeError, "partial inventory"):
            inventory(store, 1)

    def test_latest_complete_backup(self):
        """완료 표시가 없는 조각은 최신 백업으로 간주하지 않는다."""
        objects = {BASE + "/manifest.json": 2, BASE + "/000000": 1, WAL: 3,
                   BASE.replace("abcdef", "012345") + "/000000": 5}
        self.assertEqual((BASE, "12", WAL.split("/")[-1][:-3]), choose(objects))

    def test_ambiguous_history(self):
        """클러스터 또는 타임라인이 섞이면 중단한다."""
        objects = {BASE + "/manifest.json": 1, WAL: 2}
        for key in (BASE.replace("/12/", "/34/") + "/manifest.json", WAL.replace("00000001", "00000002")):
            with self.assertRaisesRegex(RuntimeError, "ambiguous"):
                choose(dict(objects, **{key: 3}))

    def test_base_same_second(self):
        """최신 백업 둘의 완료 시각이 같을 때 목록 순서로 고르지 않는다."""
        other = BASE.replace("abcdef", "012345")
        with self.assertRaisesRegex(RuntimeError, "ambiguous latest base"):
            choose({BASE + "/manifest.json": 1, other + "/manifest.json": 1, WAL: 2})

    def test_next_wal(self):
        """FF 뒤에는 다음 구간의 0번 조각을 요청한다."""
        self.assertEqual((255, "000000010000000100000000"),
                         wal_boundary("0000000100000000000000FF"))

    def test_missing_part(self):
        """완료 표시가 있어도 조각이 빠졌으면 압축 해제를 시작하지 않는다."""
        store = Mock()
        store.get.return_value = '{"prefix":"' + BASE + '","parts":["a"]}'
        with self.assertRaisesRegex(RuntimeError, "incomplete base"):
            replay(Mock(), store, {}, BASE, "12", "")
        store.download.assert_not_called()

    @patch("exercise_aws.aws", return_value={"Account": "123456789012"})
    @patch("exercise_aws.subprocess.check_output", return_value='{"account":"000000000000"}')
    def test_wrong_account(self, state, api):
        """계정 불일치 시 STS 외에는 어떤 AWS 요청도 할 수 없다."""
        with self.assertRaisesRegex(RuntimeError, "wrong AWS account"):
            target("abcdef01")
        api.assert_called_once_with("sts", "get-caller-identity")

    def test_package(self):
        """허용한 파일을 모두 읽을 수 있고 전송 한도에 들어가는지 확인한다."""
        self.assertLess(sum(map(len, upload())), 48000)


if __name__ == "__main__":
    unittest.main()
