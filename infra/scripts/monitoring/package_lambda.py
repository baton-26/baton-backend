"""표준 라이브러리로 검토한 Lambda 한 파일만 패키징한다. AWS 접근은 필요 없다."""
from hashlib import sha256
from pathlib import Path
from zipfile import ZipFile, ZipInfo

HERE = Path(__file__).resolve().parent


def package(output):
    """내용별 경로와 고정 시각을 써서 동일한 소스가 동일한 배포물이 되도록 한다."""
    code = (HERE / "sms.py").read_bytes()
    output.mkdir(exist_ok=True)
    archive = output / f"sms-{sha256(code).hexdigest()}.zip"
    with ZipFile(archive, "w") as bundle:
        bundle.writestr(ZipInfo("sms.py"), code)
    return archive


if __name__ == "__main__":
    print(package(HERE.parents[1] / "terraform" / "monitoring" / "build"))
