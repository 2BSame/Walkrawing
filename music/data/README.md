# data 폴더

Sensor Logger에서 내보낸 기록을 여기에 넣는다. zip 파일 그대로 넣어도 되고, 압축을 푼 폴더도 된다.

```
data/
  2026-11-17_15-30-00.zip        <- zip 그대로
  2026-11-17_16-10-00/           <- 압축 푼 폴더 (안에 Accelerometer.csv, Location.csv ...)
  sample/                        <- 시험용 가짜 데이터 (python walk_music.py --make-sample data/sample)
```

- 폴더/zip 이름이 결과 폴더 이름이 된다: `output/<이름>/`
- 회차를 구별하려면 이름을 바꿔 두면 편하다. 예: `01_센서확인.zip`, `02_100m보정.zip`, `03_화면끔.zip`
- 파일 이름은 대소문자 무시로 찾는다. 가속도는 `TotalAcceleration` > `Accelerometer` 순으로, 위치는 `Location`, 중력은 `Gravity`(있으면 사용).
