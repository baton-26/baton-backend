"""CloudWatch의 상태 전환을 짧은 한국어 문자로 바꾸는 Lambda 진입점."""
from datetime import datetime, timedelta, timezone
import json
import os

KST = timezone(timedelta(hours=9))
# 한 실행 환경에서 재전달된 같은 전환을 구분한다. SNS는 중복 없이 전달됨을 보장하지 않는다.
last_sent = {}


def notification(record, now):
    """정해진 토픽·계정·경보를 대조한다. AWS의 원문 사유나 설명을 전달하지 않는다."""
    source = os.environ["INPUT_TOPIC"]
    if record["EventSource"] != "aws:sns" or record["Sns"]["TopicArn"] != source:
        raise ValueError("invalid event source")
    alarm = json.loads(record["Sns"]["Message"])
    name = alarm["AlarmName"]
    labels = json.loads(os.environ["ALARM_LABELS"])
    _, partition, _, region, account, _ = source.split(":")
    expected = f"arn:{partition}:cloudwatch:{region}:{account}:alarm:{name}"
    if name not in labels or alarm["AlarmArn"] != expected or alarm["AWSAccountId"] != account:
        raise ValueError("invalid alarm")
    old, new = alarm["OldStateValue"], alarm["NewStateValue"]
    if new == "ALARM" and old in ("OK", "INSUFFICIENT_DATA"):
        status = "장애"
    elif new == "OK" and old == "ALARM":
        status = "복구"
    else:
        # 경보 생성 직후 INSUFFICIENT_DATA → OK는 복구가 아니다.
        return None

    changed = datetime.fromisoformat(alarm["StateChangeTime"])
    if not -60 <= (now - changed).total_seconds() <= 900:
        raise ValueError("invalid alarm age")
    if name in last_sent and changed <= last_sent[name]:
        return None
    message = f"[바톤 {status}] {labels[name]} {changed.astimezone(KST):%m/%d %H:%M} KST"
    if len(message.encode("utf-16-be")) > 140:
        raise ValueError("long message")
    return name, changed, message


def deliver(event, client, now):
    """한 번의 SNS 알림만 처리하고 지정한 발송 토픽에만 게시한다."""
    record, = event["Records"]
    notice = notification(record, now)
    if notice is None:
        return
    name, changed, message = notice
    client.publish(
        TopicArn=os.environ["SMS_TOPIC"],
        Message=message,
        MessageAttributes={"AWS.SNS.SMS.SMSType": {"DataType": "String", "StringValue": "Transactional"}},
    )
    last_sent[name] = changed


def handler(event, context):
    """실패는 재시도하되 예외 문자열에 입력 내용이나 발송 응답을 싣지 않는다."""
    if os.environ.get("SMS_ENABLED") != "true":
        return
    import boto3
    try:
        deliver(event, boto3.client("sns"), datetime.now(timezone.utc))
    except Exception:
        raise RuntimeError("alarm notification failed") from None
