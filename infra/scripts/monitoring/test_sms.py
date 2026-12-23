"""외부 발송 없이 SNS 입력에서 실제 발송 요청까지 확인한다."""
from datetime import datetime, timedelta, timezone
import json
import os
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import Mock, patch
from zipfile import ZipFile

import package_lambda
import sms


class NotificationTest(unittest.TestCase):
    """가상의 계정과 SNS 클라이언트만 사용한다."""

    def setUp(self):
        """개인정보가 섞인 경보 원문도 발송 결과에 복사되지 않는지 확인할 준비를 한다."""
        sms.last_sent.clear()
        self.now = datetime(2026, 12, 20, 16, 3, tzinfo=timezone.utc)
        self.client = Mock()
        self.name = "baton-prod-ops-BackupHealthy"
        self.source = "arn:aws:sns:ap-northeast-2:123456789012:events"
        self.topic = "arn:aws:sns:ap-northeast-2:123456789012:sms"
        settings = patch.dict(os.environ, INPUT_TOPIC=self.source, SMS_TOPIC=self.topic, SMS_ENABLED="true",
                              ALARM_LABELS=json.dumps({self.name: "DB 백업 검사"}))
        settings.start()
        self.addCleanup(settings.stop)

    def event(self, **changes):
        """CloudWatch가 SNS에 게시하는 상태 전환 형식을 재현한다."""
        message = dict(
            AlarmName=self.name, AWSAccountId="123456789012",
            AlarmArn=f"arn:aws:cloudwatch:ap-northeast-2:123456789012:alarm:{self.name}",
            OldStateValue="OK", NewStateValue="ALARM", StateChangeTime="2026-12-20T16:02:00.123+0000",
            NewStateReason="private@example.invalid secret", AlarmDescription="untrusted")
        message.update(changes)
        return {"Records": [{"EventSource": "aws:sns",
                             "Sns": {"TopicArn": self.source, "Message": json.dumps(message)}}]}

    def test_alarm_and_recovery(self):
        """장애와 복구는 각 한 구간 이내의 한국 시각 문자이며 다른 필드는 노출하지 않는다."""
        sms.deliver(self.event(), self.client, self.now)
        sms.deliver(self.event(OldStateValue="ALARM", NewStateValue="OK",
                               StateChangeTime=self.now.isoformat()), self.client, self.now)
        messages = [call.kwargs for call in self.client.publish.call_args_list]
        self.assertEqual([item["Message"] for item in messages],
                         ["[바톤 장애] DB 백업 검사 12/21 01:02 KST", "[바톤 복구] DB 백업 검사 12/21 01:03 KST"])
        for item in messages:
            self.assertLessEqual(len(item["Message"].encode("utf-16-be")), 140)
            self.assertEqual(self.topic, item["TopicArn"])
            self.assertNotIn("PhoneNumber", item)
            self.assertNotIn("private", str(item))
            self.assertEqual("Transactional", item["MessageAttributes"]["AWS.SNS.SMS.SMSType"]["StringValue"])

    def test_skip_initial_ok_unchanged_and_unknown(self):
        """최초 정상 판정과 상태 유지, 불확실한 복구를 통지하지 않는다."""
        for before, after in [("INSUFFICIENT_DATA", "OK"), ("ALARM", "ALARM"),
                              ("OK", "OK"), ("ALARM", "INSUFFICIENT_DATA")]:
            sms.deliver(self.event(OldStateValue=before, NewStateValue=after), self.client, self.now)
        self.client.publish.assert_not_called()
        sms.deliver(self.event(OldStateValue="INSUFFICIENT_DATA"), self.client, self.now)
        self.client.publish.assert_called_once()

    def test_replayed_or_reordered_within_runtime(self):
        """동일 실행 환경에서 중복되거나 뒤늦게 도착한 상태는 생략한다."""
        sms.deliver(self.event(), self.client, self.now)
        sms.deliver(self.event(), self.client, self.now)
        sms.deliver(self.event(OldStateValue="ALARM", NewStateValue="OK",
                               StateChangeTime="2026-12-20T16:01:00Z"), self.client, self.now)
        self.client.publish.assert_called_once()

    def test_no_false_success_on_error(self):
        """발송이 거절되면 예외가 전파되고 재시도할 수 있어야 한다."""
        self.client.publish.side_effect = [RuntimeError("failed"), {}]
        with self.assertRaises(RuntimeError):
            sms.deliver(self.event(), self.client, self.now)
        sms.deliver(self.event(), self.client, self.now)
        self.assertEqual(2, self.client.publish.call_count)

    def test_reject_wrong_topic_account_alarm_and_time(self):
        """경보 발신자가 다르거나 유효 기간을 벗어난 입력으로 문자를 보내지 않는다."""
        wrong = self.event()
        wrong["Records"][0]["Sns"]["TopicArn"] = self.topic
        for event in [wrong, self.event(AWSAccountId="999999999999"), self.event(AlarmArn="untrusted"),
                      self.event(AlarmName="not-allowed"), self.event(StateChangeTime="invalid"),
                      self.event(StateChangeTime=(self.now - timedelta(hours=1)).isoformat()),
                      self.event(StateChangeTime=(self.now + timedelta(hours=1)).isoformat())]:
            with self.assertRaises(ValueError):
                sms.deliver(event, self.client, self.now)
        self.client.publish.assert_not_called()

    def test_handler_disabled_by_default(self):
        """점검을 위해 경보를 끈 뒤 대기 중이던 이벤트가 와도 전송하지 않는다."""
        for enabled in ("false", "", "1"):
            with patch.dict(os.environ, SMS_ENABLED=enabled), patch.object(sms, "deliver") as deliver:
                sms.handler(self.event(), None)
                deliver.assert_not_called()

    def test_lambda_logs_no_event_on_error(self):
        """Lambda가 실패 사유나 원본 이벤트를 예외 메시지에 포함하지 않는다."""
        with patch.dict("sys.modules", boto3=Mock()), self.assertRaises(RuntimeError) as error:
            sms.handler(self.event(AlarmArn="untrusted"), None)
        self.assertEqual("alarm notification failed", str(error.exception))
        self.assertTrue(error.exception.__suppress_context__)

    def test_zip_is_reproducible_and_minimal(self):
        """배포물에 테스트와 별도 설정이 섞이지 않는다."""
        with TemporaryDirectory() as folder:
            archive = package_lambda.package(Path(folder))
            data = archive.read_bytes()
            self.assertEqual(data, package_lambda.package(Path(folder)).read_bytes())
            with ZipFile(archive) as bundle:
                self.assertEqual(["sms.py"], bundle.namelist())
                self.assertEqual(Path(sms.__file__).read_bytes(), bundle.read("sms.py"))


if __name__ == "__main__":
    unittest.main()
