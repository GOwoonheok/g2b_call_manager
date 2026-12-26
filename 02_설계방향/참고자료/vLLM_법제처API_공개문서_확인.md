# vLLM 과 법제처 Open API 공개 문서 확인 (참고자료 R-2)

- 작성일: 2026-12-16
- 범위: ① vLLM(OpenAI 호환 서버) 공식 문서·GitHub 문서 ② 법제처 국가법령정보 공동활용 Open API 의 **가이드 페이지(열람만)**. 폐쇄망 안에서 두 가지를 쓴다는 사용자 확인(2026-12-16, [00 §1.1](../00_설계_전제_결정사항.md))에 따라, 설계 문서 04·03·09 에 반영할 사실을 모았다.
- 하지 않은 것: 법제처 데이터 호출 주소(`lawSearch.do`, `lawService.do`, `flDownload.do`)를 **호출하지 않았다.** 대상 사이트(업종 DB 관리 시스템)에는 요청을 보내지 않았다. 검색어·URL 에 이 프로젝트의 이름·주소·내부 정보를 넣지 않았다. 이 문서에는 OC 값·내부 IP·호스트명·계정을 적지 않았다(필요한 곳은 `<OC 인증값>`, `<내부-IP>`).
- 웹 도구: WebFetch·WebSearch 를 **사용했다**(ToolSearch 로 불러옴).

## 읽는 법

| 표기 | 뜻 |
|---|---|
| **[확인]** | 이번 세션에 해당 페이지를 열어 읽었다. 단 WebFetch 는 페이지를 작은 모델로 요약해 돌려주므로, 따옴표 안 문구는 요약기가 옮긴 것이다. 코드·운영 반영 전에 원문과 한 번 대조한다 |
| **[확인(2차)]** | 공식 문서가 아닌 자료(검색 결과 조각, 다른 서비스의 안내)에서 읽었다 |
| **[확인 필요]** | 읽지 못했거나(로그인 필요·404·문서에 없음) 기억·추정에 의존한다. 단정하지 않는다 |
| **[제안]** | 이 문서의 설계 권고. 근거가 문서에 없는 숫자는 모두 이것 |

- **버전 기준(2026-12-16)**: GitHub 릴리스 페이지에서 최신은 **v0.35.0(12-08)**, 직전 v0.34.0(11-16), v0.33.0(11-02)이다 [확인: V13]. docs.vllm.ai 의 `latest` 는 "개발자 미리보기" 문서라 최신 릴리스와 다를 수 있다 [확인: V1]. 아래 vLLM 사실은 **latest 문서 기준**이며, 설치할 버전을 정하면 그 버전의 `/en/v<버전>/` 문서로 다시 대조한다. 버전에 따라 달라지는 것은 표에 버전을 적었다.
- `latest` 문서 요약에는 실무와 무관해 보이는 엔드포인트 이름(예: `/v1/systemone`)이 섞여 있었다. 이 문서는 우리가 쓰는 것만 인용했고, 그 밖의 목록은 믿지 않는다.
- 출처 번호(V1~, H1~, N1, L1~)는 맨 끝 출처 목록.

---

## 0. 한 장 결론

1. **vLLM 서버는 설계의 어댑터 가정과 맞는다.** `/v1/chat/completions`, `/v1/completions`, `/v1/models`, `/health`, `/metrics` 가 있고 기본 포트 8000 이다. `/v1/models` 의 모델 카드에 `max_model_len` 이 들어간다 → 04 §7.1 의 "컨텍스트 길이 자동 조회" 가능(단 vLLM 한정, 다른 서버는 없을 수 있음).
2. **고쳐야 할 것(04)**: ① JSON 강제의 현재 이름은 `response_format`(json_schema) 또는 `structured_outputs`(요청 본문 확장)이고, 옛 `guided_json` 등은 **v0.12.0 에서 제거**됐다. ② 추론형 모델의 응답 필드는 `reasoning` 이다(옛 이름 `reasoning_content`). ③ 인증 `--api-key`/`VLLM_API_KEY` 는 `/v1` 등 일부 경로에만 걸리고 `/health`·`/metrics` 는 열려 있다. ④ `--gpu-memory-utilization` 의 기본값과 의미가 버전에 따라 바뀌었다(0.92 → v0.34.0 부터 1.0 [확인 필요: 요약]). 04 §7.4 의 "0.85~0.90 권장 범위" 표현은 근거가 없다.
3. **통계 전송 끄기**: `VLLM_NO_USAGE_STATS=1` 과 `DO_NOT_TRACK=1`(둘 중 하나로 충분, 둘 다 둔다). 오프라인: `HF_HUB_OFFLINE=1`, `HF_HUB_DISABLE_TELEMETRY=1`, 모델은 로컬 경로로 지정.
4. **Podman 에서 GPU**: Docker 의 `--runtime nvidia --gpus all` 대신 **`--device nvidia.com/gpu=all`(CDI)**. CDI 스펙은 `nvidia-ctk cdi generate` 로 만든다. 공식 vLLM 문서가 Podman 예를 직접 싣는다. `--ipc=host` 또는 `--shm-size` 둘 중 하나가 필요하다.
5. **법제처**: OC 는 "신청한 API 인증값". 신청 절차(회원가입 → 활용신청 → 승인 확인), 영리 이용 가능·출처 표기 의무·트래픽 초과 시 제한은 공식 이용안내에서 확인했다. **서버 IP 등록, 호출 한도 수치, 오류 코드 표는 공개 페이지에서 확인하지 못했다**(로그인 뒤 또는 문서 없음). https 는 활용방법 페이지의 예시 URL 이 https 이고 개별 가이드는 http 로 적혀 있다 — 두 표기가 공존한다.
6. **첨부(HWP/PDF)**: 본문 응답의 별표서식 링크 값 앞에 `https://www.law.go.kr` 을 붙여 `/LSW/flDownload.do?flSeq=...` 로 받는다고 공식 활용방법 페이지가 안내한다. OC 필요 여부·세션 필요 여부는 문서에 없다 → 호출 시험 전 확인 항목.

---

## A. vLLM

### A.1 엔드포인트와 인증

| 항목 | 사실 | 출처·상태 |
|---|---|---|
| 우리가 쓰는 엔드포인트 | `POST /v1/chat/completions`(주), `POST /v1/completions`, `GET /v1/models`, `GET /health`, `GET /metrics`, `GET /version`. 토큰 수 계산용 `/tokenize`, `/detokenize` 도 있다 | V1 [확인] |
| 쓰지 않을 엔드포인트 | `/v1/embeddings`, `/v1/responses`, 오디오, 메시지(Anthropic 호환), 풀링·점수, `/v1/load_lora_adapter`·`/v1/unload_lora_adapter`(문서에 "local development only"), `/start_profile`·`/stop_profile`, `VLLM_SERVER_DEV_MODE=1` 이면 열리는 개발용 엔드포인트(`/server_info`, `/collective_rpc` 등), `--enable-scale-out`·`--enable-sleep-mode` 가 있어야 열리는 것들 | V1 [확인]. 운영에서 `VLLM_SERVER_DEV_MODE` 를 켜지 않는다 [제안] |
| `/v1/models` 의 컨텍스트 길이 | 서버 코드가 기본 모델 카드를 만들 때 `max_model_len=max_model_len`, `root=<모델 경로>` 를 넣는다. LoRA 어댑터 카드에는 `max_model_len` 이 없다 | V19 [확인: 소스 API 문서 v0.22.1]. 응답 예(`owned_by` 가 `vllm`, `max_model_len` 131072 같은 값)는 V20 [확인(2차)]. **latest 문서의 서버 페이지에는 이 엔드포인트 설명이 없다**(V1, V2) |
| `/v1/models` 의 모델 이름 | `--served-model-name` 에 여러 이름을 주면 서버는 모두에 응답하고 응답에는 첫 번째가 나온다. 안 주면 `--model` 값 | V3 [확인] |
| `/health` | `/health_generate` 와 함께 `--api-key` 로 인증되지 않는다. 불량 시 `/health_generate` 는 503 과 `status`·`reason`·`message` 필드를 준다 | V1 [확인] |
| `/metrics` | Prometheus 텍스트 형식, 접두사 `vllm:`, 라벨 `model_name`. 예 `vllm:num_requests_running`, `vllm:kv_cache_usage_perc`(옛 이름 `gpu_cache_usage_perc` 는 이 문서에 없음). **지표 이름은 버전마다 바뀐다**(스왑 관련·`avg_prompt_throughput_toks_per_s` 제거 등) | V18 [확인]. 설치 버전의 `/metrics` 출력으로 대조 [확인 필요] |
| API 키 | `--api-key`(여러 개 가능) 또는 환경 변수 `VLLM_API_KEY`. **`/v1`, `/v2`, `/inference`, `/cohere` 경로에만 적용**된다. `/invocations` 등 그 밖은 인증되지 않는다. 문서가 "키만 믿지 말고 리버스 프록시를 두라"고 권한다 | V2, V3, V4 [확인] |
| 인증 실패 응답 | 옛 버전(v0.9.x~v0.11.0)의 미들웨어는 `/v1` 경로에서 **`{"error": "Unauthorized"}`(error 가 문자열), 401** 을 돌려준다. 일반 오류의 `ErrorResponse` 는 `message`·`type`·`code`(error 가 객체)다 | V20 [확인(2차): 검색 결과 조각]. latest 에서 같은지 [확인 필요] |
| 알 수 없는 모델 | HTTP 404 `NotFoundError`, 메시지에 모델 이름 앞 256자까지 | V2 [확인] |
| 예약된 키 | 일부 렌더러에서 `chat_template_kwargs` 의 `tokenize`·`padding`·`max_length`·`tokenizer_kwargs` 는 예약되어 400 | V2 [확인] |
| 오류 본문이 JSON 이 아닌 경우 | 공식 문서에 정의가 없다. **평문·HTML 이 올 수 있는 경우**: 앞단 프록시·방화벽의 502/504, 인증 미들웨어가 아닌 곳의 404(`{"detail": ...}` 형태 가능), 처리되지 않은 500(평문 "Internal Server Error" 가능). 모두 [추정] | [확인 필요] → 어댑터는 본문 파싱 실패를 정상 경로로 처리하고 상태 코드·앞 200자만 기록 [제안] |

**04 §7.1 대조**: "`GET /v1/models` 가 200 이고 `LLM_MODEL` 이 목록에 있음" 은 맞다. 단 `/v1/models` 는 `--api-key` 대상(`/v1`)이라 키가 필요하고, 키 없이 쓸 수 있는 가벼운 생존 확인은 `/health` 다. 연결 시험은 **`/health`(생존) → `/v1/models`(모델·`max_model_len`) → 한 토큰짜리 `chat/completions`(생성)** 3단계를 권한다 [제안].

### A.2 서버 실행 인자 (`vllm serve`)

| 인자 | 기본값·의미(문서) | 우리 용도 | 출처·상태 |
|---|---|---|---|
| `--model` | 기본 `Qwen/Qwen3-0.6B`. "Hugging Face 모델 이름 **또는 경로**" | 로컬 디렉터리 경로(예 `/models/<모델 디렉터리>`)를 준다. 기본값에 기대면 안 된다(인터넷에서 받으려 시도) | V3 [확인] |
| `--served-model-name` | API 에서 쓰는 이름. 여러 개 가능, 응답에는 첫 이름. 없으면 `--model` 과 같음 | `LLM_MODEL` 과 같은 짧은 이름으로 고정(경로가 이름에 새지 않게) [제안] | V3 [확인] |
| `--max-model-len` | 프롬프트+출력 길이. `k/M/G` 접미사, `-1` 또는 `auto` 는 GPU 메모리에 들어가는 최대 길이. 기본은 모델 설정에서 유도 | 04 §7.3 의 "≥16k" 에 맞춰 명시(예 `16384` [제안]). **KV 캐시가 한 요청의 최대 길이도 못 담으면 서버가 기동하지 않는다.** `--max-model-len` 을 줄여도 KV 캐시 총량은 늘지 않고, 한 요청이 요구하는 크기만 준다 | V3, V14 [확인] |
| `--gpu-memory-utilization` | "이 인스턴스가 쓸 수 있는 GPU 메모리 비율(0~1)". **기본 1.0(extensible KV cache 사용 시) / 0.92(그 밖)** 로 요약됨. 릴리스 노트: v0.34.0 에서 기본이 1.0 으로 바뀜(`--no-enable-extensible-kv-cache` 로 해제) | **명시해서 둔다**(예 `0.90` [제안]) — 같은 GPU 를 다른 서비스와 나눠 쓰면 특히. 기본값이 버전마다 달라 "기본 믿기" 는 위험 | V3, V13 [확인(요약): 두 출처가 일치, 원문 대조 필요] |
| `--tensor-parallel-size` | 기본 1. GPU 여러 장에 나눌 때. 각 프로세스가 모델 전체를 읽어서 나누므로 디스크 읽기가 길어진다 | 단일 GPU 면 1 | V3, V15 [확인] |
| `--api-key` / `VLLM_API_KEY` | 위 A.1 | **환경 변수 + podman secret** 으로 준다(명령줄 인자는 `ps`·`podman inspect` 에 보인다) [제안] | V3, V4 [확인] |
| `--host`, `--port` | 포트 기본 8000. host 기본값은 문서에 없음 | 컨테이너 안에서 `--host 0.0.0.0 --port 8000`, 호스트 포트는 게시하지 않고 `pps-back` 으로만 [제안: 03 §8] | V3 [확인] |
| `--dtype` | 기본 `auto`(FP32/FP16 모델은 FP16, BF16 모델은 BF16) | 모델 기본을 따른다. 구형 GPU(BF16 미지원)에서만 `float16` 지정 [확인 필요: GPU 모델] | V3 [확인] |
| `--download-dir` | 가중치 다운로드·로드 디렉터리(기본 Hugging Face 캐시) | 로컬 경로 모델이면 불필요. 쓴다면 쓰기 가능 볼륨 | V3 [확인] |
| `--max-num-seqs`, `--max-num-batched-tokens` | **이번에 기본값을 확인하지 못했다**(문서 페이지가 잘렸거나 기술이 없음). 최적화 문서: 선점(preemption)을 줄이려면 둘 중 하나를 줄인다, 처리량 최적화는 `max_num_batched_tokens > 8192` 권장, V1 은 chunked prefill 이 기본 | 04 §7.5 의 동시성 c(4 제안)에 맞춰 `--max-num-seqs` 를 명시 [제안]. 기본값은 설치 버전에서 확인 | V16 [확인] / 기본값 [확인 필요] |
| `--generation-config` | 기본 `auto` = 모델 디렉터리의 `generation_config.json` 을 읽어 **샘플링 기본값(온도 등)을 덮어쓴다**. `vllm` 이면 vLLM 기본만 | 요청에 `temperature` 를 항상 명시하거나, 결정성이 중요하면 `--generation-config vllm` 으로 모델 제공자 기본값을 끈다 [제안] | V2, V3 [확인] |
| `--load-format` | 기본 `auto`: safetensors 먼저, 없으면 PyTorch bin | safetensors 만 반입(04 §7.7)과 일치 | V3 [확인] |
| `--trust-remote-code` | 기본 False | **켜지 않는다**(모델 저장소 코드 실행) [제안] | V3 [확인] |
| `--kv-cache-dtype` | 기본 `auto`(모델 자료형) | FP8 KV 는 평가 후 [확인 필요: 지원 하드웨어] | V3 [확인] |
| `--default-chat-template-kwargs` | 서버 기본 채팅 템플릿 인자(JSON). 요청의 `chat_template_kwargs` 가 우선 | 추론 끄기(`enable_thinking=false` 등)를 서버 기본으로 둘 때 | V3, V7 [확인] |
| `--reasoning-parser` | 파서 이름. `deepseek_r1`, `qwen3`, `glm45`, `granite` 등 목록. `none` 은 끔 | 추론형 모델을 쓸 때만. 모델별 이름은 모델 카드·V7 표 | V3, V7 [확인] |
| `--chat-template` | 파일 경로 또는 한 줄 문자열 | 모델에 채팅 템플릿이 없을 때만 | V3 [확인] |
| `--ssl-keyfile`, `--ssl-certfile` | 서버 자체 TLS | 쓰지 않는다. 같은 호스트·`pps-back` 안이면 평문, 별도 GPU 호스트면 앞단 프록시(05 §7.8) [제안] | V3 [확인] |
| `--enable-log-requests` 등 | 기본 요청 로그 꺼짐. 켜면 INFO 에 요청 ID·파라미터, DEBUG 에 프롬프트 | **프롬프트가 로그에 남지 않게** 기본값 유지, `VLLM_LOGGING_LEVEL=INFO` [제안] | V3, V4 [확인] |
| `--seed` | 기본 0(1~2^32-1 범위) | A.4 결정성 참조 | V3 [확인] |

### A.3 환경 변수, 오프라인 구동, 사용 통계

| 변수 | 사실 | 출처·상태 |
|---|---|---|
| **`VLLM_NO_USAGE_STATS=1`** | 사용 통계 수집을 끈다 | V5, V4 [확인] |
| **`DO_NOT_TRACK=1`** (또는 `VLLM_DO_NOT_TRACK=1`) | 같은 효과. `VLLM_DO_NOT_TRACK` 을 먼저 보고 없으면 `DO_NOT_TRACK` | V5, V4 [확인] |
| `~/.config/vllm/do_not_track` 파일 | 이 파일이 있어도 끈다. 설정 루트는 `VLLM_CONFIG_ROOT`(기본 `~/.config/vllm`) | V5, V4 [확인] |
| 수집 내용 | 하드웨어·모델 구성(클라우드 제공자, CPU·GPU 종류·수, 메모리, OS, 모델 아키텍처, vLLM 버전, dtype, TP 크기). 전송 대상 주소는 문서에 없음. 수집 목록은 소스 `vllm/usage/usage_lib.py` | V5 [확인]. 전송 대상 [확인 필요] |
| `HF_HUB_OFFLINE=1` | 허깅페이스 허브로 HTTP 호출을 하지 않고 캐시·로컬 파일만 쓴다(없으면 오류) | H1 [확인] |
| `HF_HUB_DISABLE_TELEMETRY=1` | HF 라이브러리 텔레메트리 전역 차단. `DO_NOT_TRACK` 도 같은 효과 | H1 [확인] |
| `TRANSFORMERS_OFFLINE=1` | **현재 Transformers 설치 문서(v5.27.0)는 `HF_HUB_OFFLINE=1` 만 안내**한다. 옛 변수의 효력은 확인하지 못했다 | H2 [확인]. 옛 변수는 [확인 필요]. 해가 없으므로 같이 두되 효력은 가정하지 않는다 [제안] |
| `HF_HOME`, `HF_HUB_CACHE` | HF 캐시 위치(기본 `~/.cache/huggingface`, 허브 캐시는 `$HF_HOME/hub`) | H1 [확인] |
| `VLLM_CACHE_ROOT` | vLLM 캐시(기본 `~/.cache/vllm`) | V4 [확인]. 읽기 전용 루트 파일시스템이면 쓰기 가능한 곳으로 [제안] |
| `VLLM_HTTP_TIMEOUT_KEEP_ALIVE` | 기본 5초 | V4 [확인] |
| `VLLM_ALLOW_LONG_MAX_MODEL_LEN` | 기본 0. 모델이 허용한 길이를 넘는 `--max-model-len` 을 허용 | **켜지 않는다**(품질 보증 없음) [제안] |
| `VLLM_SERVER_DEV_MODE` | 기본 0. 켜면 개발용 엔드포인트가 열린다 | V4, V1 [확인]. **끈다** |
| `VLLM_API_KEY` | 기본 없음 | V4 [확인] |
| `VLLM_USE_MODELSCOPE` | 기본 False. 켜면 ModelScope 에서 받는다 | V4 [확인]. 끈다 |
| `VLLM_WORKER_MULTIPROC_METHOD` | 기본 `fork`(`spawn` 가능) | V4 [확인] |

- **로컬 모델 경로**: 문서가 "모델이 디스크에 없으면 인터넷에서 받으므로, 먼저 받아 두고 **로컬 경로를 vLLM 에 준다**" 고 안내한다. 공유 네트워크 파일시스템에서는 로딩이 멈출 수 있어 **로컬 디스크 권장** [V14 확인]. 따라서 모델은 호스트 `/srv/pps/models/<모델>/`(safetensors, `config.json`, 토크나이저 파일 포함)에 두고 컨테이너에 `:ro` 로 마운트, `--model /models/<모델>` 로 준다 [제안, 03 §8].
- **구동 시 인터넷 시도 방지 세트** [제안]: `HF_HUB_OFFLINE=1`, `HF_HUB_DISABLE_TELEMETRY=1`, `VLLM_NO_USAGE_STATS=1`, `DO_NOT_TRACK=1`, `VLLM_USE_MODELSCOPE=False`(기본). 기동 후 `ss -tnp`(호스트) 등으로 컨테이너가 외부로 연결을 시도하는지 확인한다 [확인 필요: 실제 서버 시험].
- 다중 GPU 에서 IP 가 잘못 잡히면 `VLLM_HOST_IP`, `NCCL_SOCKET_IFNAME`, `GLOO_SOCKET_IFNAME` 을 준다. NCCL 초기화 오류는 `IPC_LOCK` 권한 부족이나 `/dev/shm` 미마운트에서 올 수 있다 [V14 확인]. 단일 GPU 는 해당 없음.

### A.4 출력 제어

| 항목 | 사실 | 출처·상태 |
|---|---|---|
| JSON 강제(현재 이름) | OpenAI 호환 서버에서 ① `response_format` = `{"type": "json_schema", "json_schema": {"name": ..., "schema": ...}}` ② 요청 본문 확장 `structured_outputs` = `{"json": <스키마>}`(OpenAI 클라이언트는 `extra_body`). 지원 키: `choice`, `regex`, `json`, `grammar`, `structural_tag` | V6 [확인] |
| 옛 이름 | `guided_json`, `guided_regex`, `guided_choice`, `guided_grammar`, `guided_whitespace_pattern`, 최상위 `structural_tag`, `guided_decoding_backend` 는 **v0.12.0 에서 제거**됐다고 문서가 적는다 | V6 [확인] → 04 §7.1 이 "가이드 디코딩" 이라고 부르는 것의 현재 이름은 **구조화 출력(structured outputs)** |
| `json_object` 모드 | 구조화 출력 문서에 **언급이 없다**(`json_schema` 만 설명). `LLM_JSON_MODE=object` 가 vLLM 에서 되는지는 이 문서로는 알 수 없다 | V6 [확인: 언급 없음] → 설치 버전에서 시험 [확인 필요] |
| 백엔드 | `--structured-outputs-config.backend`: `auto`(기본), `xgrammar`, `guidance`, `outlines`. `lm-format-enforcer` 는 v0.33.0 에서 deprecated, **v0.35.0 에서 제거** | V6, V13 [확인] |
| 정규식 문법 | 백엔드 정규식은 Rust 식이라 Python `re` 와 다르다. 스키마의 `pattern` 은 시험한 뒤 쓴다 | V6 [확인] |
| 프롬프트에도 스키마 | 문서가 "프롬프트에 스키마와 필드 채우는 법을 적으면 결과가 눈에 띄게 좋아진다" 고 권한다 | V6 [확인] → 04 의 "스키마를 프롬프트에도 넣는다" 와 일치 |
| 추론과 구조화 출력 | "구조화 출력은 **첫 토큰부터** 적용되므로 제약된 응답은 추론 없이 답한다"(`--reasoning-parser` 를 켜지 않은 경우). `--reasoning-parser` 를 켜면 추론이 끝난 뒤부터 제약이 걸린다. Qwen3 Coder 계열(v0.11.2+)은 `reasoning` 필드로 파싱되지 않으면 구조화 출력이 꺼질 수 있어 `--structured-outputs-config.enable_in_reasoning=True` 를 쓴다 | V6, V7 [확인] |
| `chat_template_kwargs` | 요청 본문 확장. 모델 템플릿이 쓰는 변수(예 Qwen3 의 `enable_thinking`). 서버 기본은 `--default-chat-template-kwargs`, 요청 값이 우선. 모델별: Qwen3·Granite 4.2 는 추론 기본 켜짐(`enable_thinking=False` 로 끔), DeepSeek-V3.1·Granite 3.2 는 기본 꺼짐(`thinking=True` 로 켬), Holo2 는 `thinking=False` 로 끔 | V2, V7 [확인] |
| 추론 응답 필드 | 추론 내용은 `reasoning` 필드. **옛 이름은 `reasoning_content`** 이고 코드가 옛 이름을 읽으면 조용히 빈 값을 받는다고 경고. `/v1/chat/completions` 등에서만 반환, 도구 호출은 `content` 에서만 파싱, 스트리밍에서 OpenAI 파이썬 클라이언트는 `reasoning` 속성을 공식 지원하지 않아 `getattr` 로 읽는다 | V7 [확인] |
| 추론 예산 | `--reasoning-config`(`reasoning_start_str`, `reasoning_end_str`)와 요청의 `thinking_token_budget`. 한도에 닿으면 추론 종료 문자열을 강제로 낸다. 없으면 `max_tokens` 등 일반 한도만 적용 | V7 [확인] |
| `stop`, `stop_token_ids` | `stop` 문자열은 출력에서 **제외**된다(`include_stop_str_in_output` 기본 False). `stop_token_ids` 의 토큰은 특수 토큰이 아니면 출력에 남는다 | V8 [확인] |
| `skip_special_tokens` | 기본 **True**(특수 토큰을 출력에서 뺀다). `spaces_between_special_tokens` 기본 True | V8 [확인]. 서버 요청 확장 인자로도 받는지는 서버 문서에 직접 설명이 없다 [확인 필요] |
| `max_tokens` | `SamplingParams` 기본 16 (오프라인 API 기준) | V8 [확인]. OpenAI 서버의 기본은 확인하지 못했다 → **항상 명시** [제안] |
| `temperature` | 0 이면 탐욕(greedy) 샘플링. 기본 1.0 | V8 [확인] |
| 결정성 한계 | 기본으로는 **재현성을 보장하지 않는다**(성능 우선). 같은 하드웨어·같은 vLLM 버전에서만 재현 가능. V1 의 `seed` 기본은 0. 온라인 서버에서 스케줄링 영향을 없애는 방법은 **batch invariance**(`VLLM_BATCH_INVARIANT=1`, 베타, NVIDIA 연산 능력 8.0 이상, 성능 비용 있음) | V9, V10 [확인] |

**04 §7.1 대조**: ① "`temperature=0`, `seed` 고정" 은 필요하지만 **같은 결과를 보장하지 않는다.** 모델·vLLM 버전·GPU 가 바뀌면 달라지므로 04 §6.3 의 재현성은 "같은 입력의 출력을 `report_run` 에 기록해 재생"(저장) 으로 보장하고 재실행 일치에 기대지 않는다 [제안]. ② 구조화 출력을 켜면 **스키마 위반은 사실상 사라지지만 내용의 정확성은 별개**이므로 04 §5.8~5.9 의 원문 인용 검증은 그대로 둔다. ③ 구조화 출력 + 추론형 모델 조합은 추론이 생략될 수 있어 품질 시험이 필요하다(8절).

### A.5 컨테이너 실행

| 항목 | 사실 | 출처·상태 |
|---|---|---|
| 공식 이미지 | Docker Hub `vllm/vllm-openai`. 태그: `latest`, `v<버전>`, `nightly`, 아키텍처별 `-x86_64`·`-aarch64`, `-efa` 변형 | V11, V12 [확인] |
| Podman 사용 | 문서가 "Podman 같은 다른 엔진에서도 쓸 수 있다" 고 하며 예를 싣는다: `podman run --device nvidia.com/gpu=all -v ~/.cache/huggingface:/root/.cache/huggingface --env "HF_TOKEN=..." -p 8000:8000 --ipc=host docker.io/vllm/vllm-openai:latest --model <모델>`. 이미지 이름은 `docker.io/` 를 붙인 **전체 이름** | V11 [확인] |
| GPU 노출 | Docker: `--runtime nvidia --gpus all`. Podman: **CDI** `--device nvidia.com/gpu=all`(한 장만 `nvidia.com/gpu=0`, MIG `nvidia.com/gpu=1:0`) | V11, N1 [확인] |
| CDI 준비 | `nvidia-ctk cdi generate --output=/etc/cdi/nvidia.yaml`(스펙은 `/etc/cdi` 와 `/var/run/cdi` 를 읽음), `nvidia-ctk cdi list`. Podman **4.1.0 이상**이 CDI `--device` 를 받는다. NVIDIA Container Toolkit **1.12.0** 에서 CDI 생성 추가, **1.18.0** 에서 `nvidia-cdi-refresh` 서비스(드라이버·툴킷 설치·업그레이드·재부팅 때 자동 재생성). 드라이버 제거·MIG 변경은 수동 재생성 | N1 [확인] |
| **CDI 주의** | 툴킷 **v1.20.2 로 만든 스펙은 사용자 네임스페이스 컨테이너(= rootless)를 못 띄운다**고 문서가 적는다 → 툴킷 업그레이드 후 스펙 재생성 | N1 [확인] → 프로파일 Q(rootless) 에서 중요, 반입할 툴킷 버전 확인 [제안] |
| SELinux | NVIDIA 예시는 `--security-opt=label=disable` 을 붙인다. 그 이상의 SELinux 안내는 문서에 없다 | N1 [확인]. enforcing 에서 `/dev/nvidia*` 접근 가능 여부는 **실제 서버에서 확인** [확인 필요] |
| 공유 메모리 | "`--ipc=host` 또는 `--shm-size` 로 호스트 공유 메모리를 쓸 수 있게 하라". 텐서 병렬 추론이 공유 메모리를 쓴다 | V11 [확인]. 크기 권고 수치는 문서에 없다 → 단일 GPU·TP=1 이면 `--shm-size` 로 충분, 값은 시험으로 [제안, 확인 필요]. `--ipc=host` 는 호스트 IPC 네임스페이스를 공유하므로 **프로파일 R(rootful)에서는 `--shm-size` 를 우선** [제안] |
| 모델 캐시 | 이미지 안 기본 위치 `/root/.cache/huggingface`(예시 마운트). 로컬 경로 모델은 별도 마운트(`/models`) | V11 [확인] |
| 오프라인 모델 | **Docker 페이지는 오프라인·로컬 경로 사용법을 다루지 않는다**(예시는 HF 모델 ID 뿐). 로컬 경로는 V14 로 확인 | V11, V14 [확인] |
| 이미지 크기(Docker Hub 표시) | `v0.35.0` = 전체 11.51 GB(amd64 10.00 GB, arm64 11.51 GB), `v0.35.0-x86_64-zstd` 7.89 GB, nightly(amd64) 9.65 GB. 10 GB 안팎. 압축 크기이며 풀면 더 크다 | V12 [확인: 2026-12-09 갱신분]. 풀린 크기는 [확인 필요] |
| 태그 정책 | 숫자 태그 `v<버전>` 고정, `latest`·`nightly` 는 운영에서 쓰지 않는다. 반입은 `podman save` 로 [제안, 03 §10] | V12 [확인] / 권고 [제안] |
| 이미지 CUDA 버전과 호스트 드라이버 | 이번 조사에서 **태그별 CUDA 버전과 필요한 최소 드라이버를 확인하지 못했다** | [확인 필요] → 반입 전 릴리스 노트로 대조 |
| 컨테이너 사용자 | 공식 예시는 `/root/...` 를 쓴다(root 로 실행). 비권한 사용자·읽기 전용 루트로 돌려도 되는지는 문서에 없다 | [확인 필요] → 03 §8 `pps-llm` 은 먼저 root 로 시험하고 `--cap-drop ALL`, `no-new-privileges` 를 단계적으로 적용 [제안] |

### A.6 GPU 메모리 사이징과 04 §7.4 대조

공식 문서가 직접 주는 사실은 적다.

| 사실 | 출처·상태 |
|---|---|
| KV 캐시에는 "가중치와 활성값을 뺀 나머지 메모리" 가 간다. 예산은 "`--gpu-memory-utilization` × 장치 전체 메모리" | V14 [확인] |
| CUDA 그래프가 추가 메모리를 쓴다(`enforce_eager` 로 끌 수 있음). 최신 문서는 "KV 캐시를 CUDA 그래프 캡처와 워밍업 **뒤에 실제로 남은 메모리** 로 정한다", 기동 로그에 같은 할당을 재현하는 `--kv-cache-memory` 값을 찍는다 | V15, V16 [확인] |
| "No available memory for the cache blocks" = 가중치·활성값만으로 예산을 다 씀. 해결: 이용률 올림(1.0 미만이고 GPU 를 혼자 쓸 때), 모델 양자화, TP, `--max-model-len`·`--max-num-seqs` 축소 | V14, V15 [확인] |
| 정량화 지원: AWQ(Turing~Hopper), GPTQ(Volta~Hopper), INT8 W8A8(Turing~Hopper), **FP8 W8A8 는 Ada·Hopper 필요(Volta·Turing·Ampere 미지원)**, Marlin 커널로 Ampere 에서도 FP8 가중치 실행, bitsandbytes, GGUF 표에 있음 | V17 [확인] |
| 가중치·KV 를 더하는 공식은 **공식 문서에 없다.** 선점 정책: V1 기본은 `RECOMPUTE`(스왑 아님) | V15, V16 [확인: 공식 문서에 공식 없음] |

04 §7.4.1 의 `W + KV + O` 와 토큰당 KV `2 × 층 × KV 헤드 × 헤드 차원 × 바이트` 는 **표준 어텐션(GQA 포함) 모델의 근사로 타당**하다 [일반 지식, 문서 근거 없음 — 모델 `config.json` 으로 확인]. 단 아래 점을 고친다.

| # | 04 §7.4 의 서술 | 문제 | 고칠 말 |
|---|---|---|---|
| 1 | "`gpu-memory-utilization`, 0.85~0.90 권장 범위" | 문서에 권장 범위가 없고, 기본값은 0.92(옛) / 1.0(v0.34.0~, extensible KV cache). 버전별로 달라 "기본" 에 기대면 다른 서비스와 GPU 를 나눌 때 위험 | "기본값은 버전마다 다르므로 **명시한다**(예 0.90 [제안]). 이 값은 이 vLLM 인스턴스가 쓸 총 메모리의 비율" |
| 2 | `O = 2 GB + (W+KV)×10%` | vLLM 은 이런 식으로 더하지 않는다. **예산(이용률 × 총 메모리)에서 가중치·활성값·CUDA 그래프를 빼고 남은 만큼이 KV 풀** 이 된다. O 는 계산 입력이 아니라 결과 | "필요량" 이 아니라 "**들어가는지**": `이용률 × 총 메모리 − W − 활성값·그래프(약 수 GB, [제안]) ≥ KV(c×L)` 로 확인하고, 기동 로그의 KV 캐시 토큰 수(로그 문구는 버전 확인 [확인 필요])로 최종 판정 |
| 3 | KV = c × L × 토큰당 바이트 | vLLM 의 KV 는 **블록 풀을 요청들이 나눠 쓴다**(페이지드). c·L 곱은 보수적 상한이고 실제는 사용 토큰 합. 단 기동 조건은 "풀이 한 요청의 `max_model_len` 을 담을 것" | "c×L 은 상한, 최소 조건은 풀 ≥ `max_model_len`" 추가 |
| 4 | 8비트(FP8/INT8) 를 같은 줄로 | FP8 W8A8 은 Ada·Hopper 필요. Ampere(A100 등)는 INT8(W8A8) 또는 Marlin 가중치 FP8 | "GPU 세대에 따라 가능한 8비트 방식이 다르다" 각주 + Q-27 의 GPU 모델 확인 |
| 5 | KV FP8 "서버·모델 지원 확인 필요" | `--kv-cache-dtype`(기본 auto) 가 있음은 확인. 지원 하드웨어는 [확인 필요] | 그대로 유지 |
| 6 | 모델 구조 가정 | 표의 층·헤드 수는 가정값(04 가 명시). **슬라이딩 윈도우·MLA·하이브리드 모델은 토큰당 KV 가 다르다** [일반 지식, 확인 필요] | "표준 어텐션 모델 기준" 한 줄 |

---

## B. 법제처 국가법령정보 공동활용 Open API

범위: 공개 가이드·안내 페이지 **열람만**. 데이터 호출 주소는 호출하지 않았다. [09 §6](../../01_소스분석/09_업무도메인_사업맥락.md)(접근 방식, 신청·IP·한도, target 표, 시행일·폐지·변경이력, 파일 방식)에 이미 있는 것은 반복하지 않고 **비어 있던 부분**만 채웠다. 호스트는 가이드가 `www.law.go.kr` 로 적고, 포털은 `open.law.go.kr` 이다(둘 사이에 301 리다이렉트가 있음 [확인]).

### B.1 인증·신청·이용 조건

| 항목 | 사실 | 출처·상태 |
|---|---|---|
| OC 의 의미 | 모든 가이드 요청변수 표에서 `OC` = "**신청한 API 인증값**"(문자열, 필수). 샘플 URL 은 `OC=test` | L2, L3 [확인] |
| OC 가 무엇에서 나오나 | 같은 법제처 계열의 **국민참여입법센터** API 안내는 "OC 는 가입한 ID 에서 @ 앞부분" 이라 한다. 공동활용 쪽도 같다는 커뮤니티 자료가 있으나 공식 페이지에서는 확인하지 못했다 | L12 [확인(2차): 다른 서비스]. 공동활용은 [확인 필요] → 발급 화면(`API인증키관리`, 로그인 뒤)에서 확인 |
| 신청 절차 | "회원가입 후 OPEN API 를 선택해 **활용신청**을 하고, **신청 리스트에서 승인 결과를 확인한 뒤** 사용한다". 신청 시 "활용하고자 하는 공동활용 데이터를 선택" 한다. 가입 때 OPEN API 신청을 동시에 할 수 있다(공지 2015-07-03). **운영신청 시에는 개발한 어플리케이션 내용을 활용사례로 등록해야 한다** | L5, L8 [확인] |
| 승인 기간 | 문서에 없다. 2015년 지원사례에 "일주일이 지나도 승인이 안 난다", "승인 기간 문의" 가 있을 뿐 | L7 [확인: 2015년 사례] → 기간은 [확인 필요]. 06 일정에 **승인 대기 여유**를 둔다 [제안] |
| 로그인 뒤에만 있는 메뉴 | `OPEN API 신청`(cuAskList), `API인증키관리`(usrOcInfoMod), `IP 접속이력`(ipErrorCheck), `오류자가진단`(selfDiagnosis), `통합오류신고` 는 로그인 화면만 보였다. FAQ 페이지는 404 였다 | L1, L5 [확인: 열람 불가] |
| **서버 IP·도메인 등록** | **공개 페이지에서 확인하지 못했다.** 신청서 항목(시스템 홈페이지명·도메인·서버 장비 IP)은 로그인 뒤. 단서: ① 활용방법 페이지의 메뉴에 "IP 접속이력"·"오류자가진단" 이 있다 ② 2015년 지원사례에 "방화벽 때문에 허용 신청을 위한 IP 를 알고 싶다"(법제처 서버 IP 를 묻는 질문), "승인받은 OC 로 시험했더니 **등록 사용자 전용 안내 메시지**", "'유관기관 서비스 AP 에 등록된 사용자에게만' 접근 허용" 이 있다 ③ 국민참여입법센터 안내는 "신청 시 서버 IP 를 입력, 공인 IP 권장(필수 아님), **신청한 IP 에서만 허가**, 동시다발 호출이 많으면 그 ID 의 등록 IP 가 차단될 수 있다" 고 한다 | L7 [확인], L12 [확인(2차)]. 공동활용 API 의 IP 등록 의무는 [확인 필요](09 §6.2 와 같은 결론) → Q-26 |
| 호출 한도 | **수치는 없다.** 이용안내: "**트래픽 초과로 인해 시스템에 부하가 발생할 경우**" 등에 서비스 이용이 제한될 수 있다. 상업적 이용이 불가한 API 를 상업적으로 쓴 경우, 이용조건 위반·제3자 권리 침해·불법행위 악용 때도 통제된다 | L5 [확인] |
| 이용 조건 | 법령정보는 "**영리 목적의 이용을 포함하여 자유로운 활용이 보장**" 된다(비공개 대상·제3자 권리 포함 정보 제외). 이용자는 공익·타인의 권리를 침해하지 않고 신의에 따라 성실히 이용해야 한다. **출처 표기 의무**: 법제처 법령정보를 활용·제공할 때 출처를 표기해야 하고, 표기하지 않거나 법제처 외 기관으로 적으면 형사처벌을 받을 수 있다고 안내. **위조·변조해 제공하거나 근거자료로 제출하는 행위 금지**. 법령정보는 **법적 효력이 없고** 참고자료로 쓴다(효력은 관보) | L5, L9 [확인] |
| 약관 | 포털에 "이용약관" 메뉴는 없고 가장 가까운 것이 "법적효력/저작권" 이다 | L1 [확인] |
| 응답 형식 | `type` 변수: **HTML / XML / JSON**. 현행법령 목록 가이드는 `type` 을 필수(char)로 표기, 시행일 법령 본문 가이드는 **HTML/XML/JSON/MD** 이고 "생략 시 기본값 XML". (09 §6.1 은 "생략 시 XML" 로 적음 — 목록 가이드와 본문 가이드의 표기가 다르므로 **`type` 은 항상 명시**) | L2, L3 [확인] |
| **https 지원** | 활용방법 페이지의 예시 URL 은 **`https://www.law.go.kr/DRF/lawSearch.do?...`** 이고 파일 다운로드도 `https://www.law.go.kr/LSW/flDownload.do?...`. 반면 개별 가이드의 "요청 URL" 은 `http://www.law.go.kr/DRF/...` 로 적혀 있다. 즉 **공식 문서 안에 두 표기가 공존**하며 http 를 막는다는 문구는 없다. OPEN LAW MCP 커넥터는 `https://www.law.go.kr/lawmcp`(인증키 불필요) | L4, L2, L3, L10 [확인]. 폐쇄망 경로(프록시·검사 장비)에서의 https 동작은 [확인 필요] |
| 데이터 갱신 | "제공 정보가 **실시간 연계되어 제공**" 된다는 문구만 있고 갱신 주기·지연 수치는 없다. 법령 이력은 `법령이력조회` 와 `lsHstInf(regDt)` 목록으로 본다(09 §6.4). 공공데이터포털의 "공공데이터연계목록" CSV 는 API별 갱신주기·서비스/삭제 여부·활용가이드 URL 을 담은 **메타데이터**(1회성 데이터, 무료) | L6, L11 [확인]. 시행·폐지 반영 지연은 [확인 필요] |
| 공지에서 본 변경 | 공지 17건(2015~2023): 별표서식 PDF 다운로드 추가(2019-01-03), 법령 체계도·신구법·3단비교 XML 추가(2022-08-26), 위원회 결정문 추가(2023-11-20) 등. **https 전환·호출 한도·인증값 정책** 공지는 없다 | L8 [확인] |

### B.2 폐쇄망 호출 설계에 영향이 있는 사항

| 항목 | 사실 | 출처·상태 | 설계 영향 |
|---|---|---|---|
| 페이지네이션 | 목록: `display` 기본 20·**최대 100**, `page` 기본 1, 응답에 `totalCnt` | L2 [확인] | 100건씩 `page` 를 올려 `totalCnt` 까지 순회. 1회 응답 크기는 문서에 없다 → 상한을 설정으로(`LAW_API_*` 크기 상한 [제안]) |
| 본문 크기 | **응답 크기에 관한 문구가 없다.** 본문은 `JO`(조 번호)를 생략하면 **모든 조**를 준다(기본값) | L3 [확인] | 큰 법령 한 건이 수 MB 일 수 있다 [추정]. 크기 상한을 두되 초과 시 `JO` 단위 조회로 낮춤 [제안] |
| 본문 호출 식별자 | `ID`(법령 ID, 현행 본문) 또는 `MST`(법령 마스터 번호 = `lsi_seq`) 중 하나 필수, `MST` 를 쓰면 `efYd`(시행일자) 필수, `ID` 로 조회하면 `efYd` 는 무시 | L3 [확인] | LawGateway 가 호환 계층에서 이 규칙을 검증 |
| 첨부 파일 경로 | 본문 응답의 `<별표단위>` 안 **`<별표서식파일링크>`(HWP)**, **`<별표서식PDF파일링크>`(PDF)** 값을 가져와 **"`https://www.law.go.kr` 뒤에 덧붙여 호출"** 하면 물리 파일을 받는다. 예 `https://www.law.go.kr/LSW/flDownload.do?flSeq=<번호>`. 조문·별표 속 이미지 파일 링크 필드(`별표서식이미지파일링크` 등)도 있다. HWP 와 PDF 둘 다 받을 수 있다는 문구가 있고 PDF 는 2019-01-03 공지 | L4, L3, L8 [확인] | LawGateway 가 링크를 **상대→절대 URL** 로 바꿔 받는다. `flDownload` 호출은 허용 목록에 호스트·경로를 따로 올린다(05 §7.8) |
| `flDownload` 의 OC·쿠키·Referer·Content-Type | **문서에 없다.** 예시 URL 에 OC 가 없다 | L4 [확인: 언급 없음] | 호출 시험(승인된 서버에서) 전에는 단정 금지 [확인 필요]. 받은 응답의 `Content-Type`·크기를 검사하고(HTML 오류 페이지가 파일로 저장되지 않게) 매직 바이트 확인 [제안] |
| 오류 코드·실패 응답 형식 | **공식 가이드 페이지에는 오류 코드 표가 없다**(각 가이드는 "통합 오류신고" 링크만). `오류자가진단` 은 로그인 뒤. 09 §6.1 에 2차 자료 사례(OC 누락 400, "사용자 정보 검증 실패" 응답, 빈 응답·HTML) | L2, L3 [확인: 없음] | 응답 본문이 **HTML 이거나 비어 있거나 XML 오류 문구** 일 수 있다고 보고 **형식 검증 → 재시도 → 캐시 폴백**(04 §3.3). 오류 분류는 `external_call_log` 의 오류 분류로 |
| 접속 이력 | 포털에 "IP 접속이력" 이 있다(내용은 로그인 뒤) | L1 [확인] | 차단·IP 불일치가 의심되면 **서버 로그와 포털의 접속 이력을 대조**하는 절차를 09 §6 체크리스트에 [제안] |
| 인증 없는 경로 | OPEN LAW MCP(`https://www.law.go.kr/lawmcp`)는 "별도 로그인·인증키 불필요". 법령 검색·열람용 에이전트 커넥터 | L10 [확인] | **이 설계는 쓰지 않는다**(OC·IP 통제와 감사 대상 밖 경로가 생긴다). 허용 목록에 올리지 않는다 [제안] |
| 직접 호출의 IP | 승인된 IP 에서만 허용될 가능성이 있다(B.1). 프록시·게이트웨이·NAT 뒤라면 **법제처가 보는 출발지 IP 는 그 장비의 것** | L12 [확인(2차)] | Q-26: 등록해야 할 IP 는 `pps-worker` 호스트가 아니라 **외부로 나가는 장비의 주소** 일 수 있다 |

---

## C. 04·03·09 문서에 반영할 것

대상 문서는 다른 작성자가 고치는 중이다. 이 표는 **제안**이며 이 조사 담당은 설계 문서를 고치지 않았다.

### C.1 04 데이터·AI 파이프라인

| 절 | 반영할 내용 | 근거 |
|---|---|---|
| §7.1 구조화 출력 행 | "`response_format`(json_schema) 또는 `structured_outputs`(요청 본문 확장)". 옛 `guided_json` 계열은 v0.12.0 에서 제거. `LLM_JSON_MODE=object` 는 vLLM 문서에 설명이 없어 **시험 후** 사용(실패 시 `schema` → 프롬프트 + 검증 재시도로 복구) | A.4 |
| §7.1 헬스 행·연결 시험 | `/health`(키 불필요) → `/v1/models`(키 필요, `max_model_len` 읽기) → 한 토큰 생성의 3단계. `max_model_len` 이 없는 서버(Ollama, 범정부 게이트웨이 등)는 프로필의 수동 값 사용. 모델 이름은 `--served-model-name` 과 일치 | A.1, A.2 |
| §7.1 인증 행 | `Authorization: Bearer` 는 `/v1` 경로만 보호. `/health`·`/metrics`·`/version` 은 열려 있으므로 **`pps-back` 안에서만 닿게** 하고 호스트 포트를 게시하지 않는다. 별도 GPU 호스트면 앞단 프록시·방화벽(05 §7.8) | A.1 |
| §7.1 파라미터 행 | `temperature=0`·`seed` 는 **결정성을 보장하지 않는다**(같은 하드웨어·버전에서만). 재현은 저장된 출력으로. 필요 시 `VLLM_BATCH_INVARIANT=1`(베타, 성능 비용). `max_tokens` 는 항상 명시. 모델 폴더의 `generation_config.json` 이 샘플링 기본값을 덮을 수 있으므로 요청마다 `temperature` 명시 또는 `--generation-config vllm` | A.2, A.4 |
| §7.1 어댑터 견고성(신설 항목) | ① 응답 `message.reasoning`(옛 `reasoning_content`) 를 **둘 다** 읽고 `content` 만 본문으로 쓴다 ② 오류 본문이 `{"error": "문자열"}`(인증 실패), `{"error": {message,type,code}}`, 비JSON(프록시·평문)일 수 있으니 셋 다 파싱 실패 없이 처리 ③ `finish_reason=length` 는 추론에 토큰을 다 쓴 경우일 수 있어 `thinking_token_budget`·`enable_thinking=false` 로 예산 관리 ④ 404 는 모델 이름 오류(`served-model-name` 확인) | A.1, A.4 |
| §7.2 vLLM 행 | "가이드 디코딩" → "구조화 출력(structured outputs: xgrammar·guidance·outlines 백엔드)". 기본 포트 8000 확인됨 | A.2, A.4 |
| §7.3.1 문맥 길이 | `--max-model-len` 을 명시하고 프로필의 컨텍스트 길이와 일치시킨다. KV 가 한 요청의 최대 길이를 못 담으면 기동 실패 | A.2 |
| §7.4.1 | A.6 의 표 6개 항목. 특히 "0.85~0.90 권장 범위" 삭제, `O` 항 대신 "들어가는지 확인 식", 기동 로그로 최종 판정, FP8 은 GPU 세대 조건 | A.6 |
| §7.5 | `--max-num-seqs` 를 c 에 맞춰 명시(기본값은 설치 버전에서 확인). 처리량 가정은 그대로 [제안] 유지 | A.2 |
| §7.6 개발 구성 | 같은 요청이 Ollama·vLLM 에서 같은 형식으로 오는지 계약 시험에 **구조화 출력 요청**과 **추론 필드** 케이스를 넣는다 | A.4 |
| §7.7 가중치 반입 | 로컬 경로 모델은 `--model /models/<모델>`, `HF_HUB_OFFLINE=1`. safetensors 만(기본 `--load-format auto` 가 safetensors 우선) | A.2, A.3 |
| §3.3 `LawGateway` | B.2 의 모든 행: `display` 100 순회, `type` 항상 명시(`XML`/`JSON`), 응답 형식 검증, 본문 크기 상한·`JO` 단위 대체, 첨부 상대링크→`https://www.law.go.kr` 절대화, `flDownload` 응답 `Content-Type`·크기 검증, `LAW_API_BASE_URL` 은 `https` 기본(가이드의 http 표기는 호환 계층 입력으로 허용) | B.2 |
| §3.3 UI·출처 | 법제처 데이터를 화면에 보일 때 **출처 표기**와 "**법적 효력 없음, 참고자료**" 문구(08 §3.8 법령 검색 모달). 위조·변조 금지 → 원문 해시 보관(09 §6.5 와 일치) | B.1 |
| §2 법령 소스 | "서버 IP 등록·호출 한도는 공식 근거를 못 찾았다" 를 "공개 페이지에서는 확인 불가(로그인 뒤). 이용안내에 트래픽 초과 시 제한 문구" 로 갱신. https 는 활용방법 페이지 예시가 https | B.1 |

### C.2 03 Podman 배포설계 (`pps-llm` 유닛, §8)

| 항목 | 반영할 내용 |
|---|---|
| 이미지 | `docker.io/vllm/vllm-openai:v<고정 버전>`(전체 이름, 숫자 태그). 2026-12-16 기준 최신 릴리스 v0.35.0 [확인]. 크기 약 10 GB(압축), 반입 목록(01 §11)에 기재 |
| GPU | `--device nvidia.com/gpu=all`(Quadlet 에서의 키 이름은 [참고자료 R-1](호환성_Podman4.9_Rocky8_GPU_확인.md) 로 확인). CDI 스펙 생성 `nvidia-ctk cdi generate --output=/etc/cdi/nvidia.yaml`(반입한 NVIDIA Container Toolkit 필요, 1.12.0 이상, 자동 재생성은 1.18.0 이상). **툴킷 v1.20.2 스펙은 rootless 에서 실패** → 프로파일 Q 에서는 다른 버전 또는 재생성. 드라이버·CUDA 는 이미지 요구와 대조 [확인 필요] |
| 공유 메모리 | `--shm-size`(값 [제안]·시험) 우선, `--ipc=host` 는 프로파일 R 에서 피한다 |
| 환경 변수 | `VLLM_NO_USAGE_STATS=1`, `DO_NOT_TRACK=1`, `HF_HUB_OFFLINE=1`, `HF_HUB_DISABLE_TELEMETRY=1`, `VLLM_API_KEY`(podman secret `pps_llm_key`, env 형식), `VLLM_CACHE_ROOT`·`HF_HOME`(쓰기 가능 위치) |
| 인자 | `--model /models/<모델> --served-model-name <LLM_MODEL> --max-model-len <값> --gpu-memory-utilization <값> --max-num-seqs <값> --host 0.0.0.0 --port 8000`. `--api-key` 인자는 쓰지 않고 환경 변수. `--trust-remote-code` 금지 |
| 마운트 | 모델 `/srv/pps/models/<모델>:/models:ro`, 캐시 쓰기 볼륨 1개(`VLLM_CACHE_ROOT`). SELinux 라벨 옵션은 서버에서 시험 [확인 필요] |
| 네트워크·포트 | 호스트 게시 없음, `pps-back` 에서만 `http://pps-llm:8000/v1` |
| 보안 옵션 | `--cap-drop ALL`·`no-new-privileges`·읽기 전용 루트는 단계 적용(공식 문서에 비권한 실행 근거 없음) |
| 기동 확인 | `/health` 200 → `/v1/models` 에 `LLM_MODEL` → 한 토큰 생성. 모델 적재에 수 분이 걸릴 수 있어 `TimeoutStartSec` 넉넉히 [제안] |

### C.3 09 폐쇄망 연계 점검 (§3 법제처, §4 LLM, §6 체크리스트)

| 절 | 반영할 내용 |
|---|---|
| §3 | 법제처 항목 B.1 의 표 요약. **누가 확인하나**: OC 소유자가 포털에 로그인해 `API인증키관리`·`IP 접속이력`·`오류자가진단` 을 열람(값은 문서에 적지 않고 "등록됨/아님, IP 주소는 `<내부-IP>`" 만) |
| §3 | 호출 한도·IP 등록·승인 기간은 **공개 문서에 없으므로** 법제처 문의 또는 PPS_flash 운영자 확인 항목으로 둔다(Q-26). 법제처 문의 번호는 이 문서에 옮기지 않았다 — 포털 하단 "사용신청 및 이용문의" 참조 |
| §3 | `OPEN LAW MCP`(인증키 불필요 경로) 는 허용 목록 밖으로 명시 |
| §4 | LLM 연결 시험 3단계, 키 보호 범위(`/v1` 만), `/health`·`/metrics` 노출 주의, 통계 전송 차단 변수 세트, 로컬 모델 경로, CDI 점검 명령(읽기 전용): `nvidia-smi`, `nvidia-ctk cdi list`, `ls /etc/cdi /var/run/cdi` |
| §6 | 서버에서 확인: ① 컨테이너 안에서 `/v1/models` 의 `max_model_len` ② 기동 후 외부 연결 시도 없음(`ss -tnp`) ③ 이미지의 CUDA 와 호스트 드라이버 호환 ④ `flDownload` 응답 형식(허가된 경로에서만) |

---

## 확인하지 못한 것

| # | 항목 | 이유 | 다음에 할 일 |
|---|---|---|---|
| 1 | 법제처 **서버 IP/도메인 등록 의무**, 신청서 항목, 승인 기간 | 신청·인증키관리·IP 접속이력·오류자가진단 페이지가 로그인 뒤, FAQ 는 404 | OC 소유자가 로그인해 확인하거나 법제처에 문의(Q-26) |
| 2 | 호출 한도 수치(초당·일일), 차단 조건 | 공개 문서에 없음. 이용안내에는 "트래픽 초과 시 제한" 문구만 | 법제처 문의, PPS_flash 운영 경험 |
| 3 | 오류 코드 표, 실패 응답 본문 형식 | 가이드 페이지에 없음 | 호출 시험(승인된 서버·허용 경로)에서 실측해 09 §6 에 기록 |
| 4 | `flDownload.do` 가 OC·쿠키·Referer 를 요구하는지, `Content-Type` | 활용방법 페이지에 예시 URL 만 있음 | 허용된 경로에서 1건 시험(HEAD 가능 여부 포함) |
| 5 | 법제처 응답의 1회 최대 크기, 법령 개정 반영 지연 | 문서에 수치 없음("실시간 연계" 문구만) | 실측 |
| 6 | 폐쇄망 경로(프록시·검사 장비·정부 CA)를 거친 https 동작 | 환경 의존 | Q-26, 05 §7.8 신뢰 번들 시험 |
| 7 | vLLM 최신(v0.35.0)의 `/v1/models` 응답 필드 전체, 오류 본문 정의(latest 에서의 `{"error":"Unauthorized"}` 유지 여부) | latest 서버 문서에 설명이 없고, 확인은 v0.22.1 소스 문서·옛 버전 검색 조각 | 설치할 버전의 `/en/v<버전>/` 문서와 실제 응답 |
| 8 | `--max-num-seqs`·`--max-num-batched-tokens` 기본값, `--host` 기본값 | 문서 페이지 일부 미열람 | 설치 버전 `vllm serve --help` |
| 9 | `--gpu-memory-utilization` 기본 1.0(v0.34.0~) 의 원문 문구 | 릴리스 노트와 CLI 문서의 **요약**으로만 확인 | 원문 대조 후 03·04 에 값 명시 |
| 10 | `json_object` 모드 지원, `skip_special_tokens`·`stop_token_ids` 가 서버 요청 필드인지 | 서버 문서에 설명 없음 | 설치 버전에서 요청 시험 |
| 11 | 이미지의 CUDA 버전·필요 드라이버, 비권한(비 root) 실행 가능 여부, 풀린 이미지 크기, `--shm-size` 권장값 | 공식 페이지에 없음 | 릴리스 노트, 실제 기동 시험 |
| 12 | Podman 4.9.4 에서 CDI·SELinux enforcing 의 GPU 접근, Quadlet 의 `AddDevice`·`ShmSize` 지원 | 실제 서버 필요(R-1 이 문서 범위 조사) | R-1, 서버 시험 |
| 13 | `TRANSFORMERS_OFFLINE` 의 현재 효력 | 현재 Transformers 문서는 `HF_HUB_OFFLINE` 만 안내 | 설치한 transformers 버전 문서 |
| 14 | vLLM 사용 통계의 전송 대상 주소 | 문서에 없음 | 소스 `usage_lib.py` 검토 또는 방화벽 차단으로 갈음 |
| 15 | WebFetch 가 돌려준 문구의 정확도 | 작은 모델 요약을 거침 | 04·03 에 숫자·인자 이름을 옮기기 전 원문 대조 |

---

## 출처

열람일은 모두 2026-12-16. 법제처 페이지는 **가이드·안내 열람만** 했고 데이터 호출 주소는 호출하지 않았다.

| ID | URL | 내용 |
|---|---|---|
| V1 | `https://docs.vllm.ai/en/latest/serving/online_serving/` | 엔드포인트 목록, `/health` 인증 제외(latest 개발판) |
| V2 | `https://raw.githubusercontent.com/vllm-project/vllm/main/docs/serving/online_serving/openai_compatible_server.md` | API 키 적용 범위, `chat_template_kwargs`, 404, `generation_config` |
| V3 | `https://docs.vllm.ai/en/latest/cli/serve/` | `vllm serve` 인자(일부 미열람) |
| V4 | `https://docs.vllm.ai/en/latest/configuration/env_vars/` | 환경 변수(끝 4,856자 미열람) |
| V5 | `https://docs.vllm.ai/en/latest/usage/usage_stats/` | 사용 통계 끄기 |
| V6 | `https://docs.vllm.ai/en/latest/features/structured_outputs/` | 구조화 출력, 옛 이름 제거 |
| V7 | `https://docs.vllm.ai/en/latest/features/reasoning_outputs/` | 추론 파서, `reasoning` 필드 |
| V8 | `https://docs.vllm.ai/en/latest/api/vllm/sampling_params/` | 샘플링 인자 |
| V9 | `https://docs.vllm.ai/en/latest/usage/reproducibility/` | 재현성 |
| V10 | `https://docs.vllm.ai/en/latest/features/batch_invariance/` | 배치 불변성 |
| V11 | `https://docs.vllm.ai/en/latest/deployment/docker/` | 공식 이미지, Podman 예, 공유 메모리 |
| V12 | `https://hub.docker.com/v2/repositories/vllm/vllm-openai/tags/` (조회 2회) | 태그·크기 |
| V13 | `https://github.com/vllm-project/vllm/releases` | v0.35.0/v0.34.0/v0.33.0 변경(앞 100,000자만 열람) |
| V14 | `https://docs.vllm.ai/en/latest/usage/troubleshooting/` | 로컬 경로, 메모리, NCCL, `max_model_len` |
| V15 | `https://docs.vllm.ai/en/latest/configuration/conserving_memory/` | 메모리 절약 |
| V16 | `https://docs.vllm.ai/en/latest/configuration/optimization/` | KV 캐시 크기 결정, 선점 |
| V17 | `https://docs.vllm.ai/en/latest/features/quantization/` | 양자화 지원 표 |
| V18 | `https://docs.vllm.ai/en/latest/design/metrics/` | `/metrics` |
| V19 | `https://docs.vllm.ai/en/v0.22.1/api/vllm/entrypoints/openai/models/serving/` | 모델 카드 `max_model_len`(v0.22.1) |
| V20 | WebSearch 결과 조각: production-stack PR 638(`/v1/models` 예시), v0.9.x~v0.11.0 api_server 문서(인증 실패 본문) | 2차 |
| H1 | `https://huggingface.co/docs/huggingface_hub/package_reference/environment_variables` | `HF_HUB_OFFLINE` 등 |
| H2 | `https://huggingface.co/docs/transformers/installation` | 오프라인 모드(v5.27.0) |
| N1 | `https://docs.nvidia.com/datacenter/cloud-native/container-toolkit/latest/cdi-support.html` | CDI, Podman 4.1.0, 툴킷 버전 |
| L1 | `https://open.law.go.kr/LSO/openApi/guideList.do` | 가이드 목록·메뉴 구조 |
| L2 | `https://open.law.go.kr/LSO/openApi/guideResult.do?htmlName=lsNwListGuide` | 현행법령 목록 가이드 |
| L3 | `https://open.law.go.kr/LSO/openApi/guideResult.do?htmlName=lsEfYdInfoGuide` | 시행일 법령 본문 가이드 |
| L4 | `https://open.law.go.kr/LSO/openApi/openApiManual.do` | 활용방법(https 예시, 별표 파일 다운로드) |
| L5 | `https://open.law.go.kr/LSO/information/guide.do` | 이용안내(절차·제한·출처) |
| L6 | `https://open.law.go.kr/LSO/information/service.do` | 공동활용 서비스란("실시간 연계") |
| L7 | `https://open.law.go.kr/LSO/lab/supportCase.do` | 지원사례(2015년 IP·승인 사례) |
| L8 | `https://open.law.go.kr/LSO/support/noticeList.do` | 공지사항 17건 |
| L9 | `https://www.law.go.kr/LSW/legalCopyright.do?menuId=803&subMenuId=79` | 법적 효력·이용 조건 |
| L10 | `https://open.law.go.kr/LSO/mcp/mcpConnectGuide.do` | OPEN LAW MCP |
| L11 | `https://www.data.go.kr/data/15165760/fileData.do` | 공공데이터연계목록(메타데이터) |
| L12 | WebSearch 결과 조각: `opinion.lawmaking.go.kr` 입법정보 API 운영 안내·문의 답변 | 2차(국민참여입법센터, 다른 서비스) |
| 열람 불가 | `.../cuAskList.do`, `.../lab/selfDiagnosis.do`, `.../lab/ipErrorCheck.do`(로그인 화면), `.../support/faq.do`(404), `.../lab/sampleCode.do`(코드 없음) | |
| 내부 | [04 §7](../04_데이터_AI파이프라인_설계.md), [09 §6](../../01_소스분석/09_업무도메인_사업맥락.md), [00](../00_설계_전제_결정사항.md), [R-1](호환성_Podman4.9_Rocky8_GPU_확인.md), [podman 확인](podman_공식문서_확인.md) | |
