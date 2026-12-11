# Moneflect Google ADK service

Stateless Python service for the request and response contract in `docs/ai-agent-context.md`. It accepts only a sanitized snapshot and a prompt, calls a Google ADK Gemini agent with Google Search, and returns proposed actions. It never writes ledger data. The Android client remains responsible for sanitizing context, reviewing/executing actions locally, and refreshing Room-backed UI.

## Run locally

Requires Python 3.11+ and a Gemini API key. From this directory:

```powershell
py -m venv .venv
.venv\Scripts\Activate.ps1
pip install -r requirements.txt
$env:GOOGLE_API_KEY = "your-key"
$env:MONEFLECT_API_TOKEN = "local-development-token"
uvicorn main:app --host 127.0.0.1 --port 8080
```

Send `POST http://127.0.0.1:8080/` with `Content-Type: application/json`, optional `Authorization: Bearer <MONEFLECT_API_TOKEN>`, and the documented `{ "prompt": ..., "context": {...} }` body. `GET /health` is a liveness check. When `MONEFLECT_API_TOKEN` is unset, auth is disabled for local development; set it in any reachable deployment. Use HTTPS at the deployment ingress.

## Deploy

Build with `docker build -t moneflect-adk .` and run with `GOOGLE_API_KEY` and `MONEFLECT_API_TOKEN` supplied as runtime secrets. For Cloud Run, set `GOOGLE_GENAI_USE_VERTEXAI=TRUE`, `GOOGLE_CLOUD_PROJECT`, and `GOOGLE_CLOUD_LOCATION`, grant the service identity Vertex AI User, and supply `MONEFLECT_API_TOKEN` from Secret Manager. Never put provider keys or a shared bearer token in the Android APK.

The service limits the serialized context to 48 KB, creates a fresh in-memory ADK session per request, deletes it afterward, and validates proposed IDs and categories against the submitted snapshot. Invalid or invented local references are dropped. The client must still validate actions and execute them transactionally against Room. Do not log prompts, contexts, or model output in production.

ADK's built-in `adk web` interface is intended for development; serve this API with the included FastAPI app for deployment.

## Personal Cloud Run deployment

Deployed privately to project `personal-use-d8775`, region `asia-south1`, service `moneflect-adk`. Cloud Run IAM authentication is required. The runtime uses the dedicated service account `moneflect-adk-runtime@personal-use-d8775.iam.gserviceaccount.com` with the Vertex AI User role. Runtime settings are in `cloudrun.env.yaml`. The live service URL is available with:

```powershell
gcloud run services describe moneflect-adk --project=personal-use-d8775 --region=asia-south1 --format="value(status.url)"
```

Only principals granted `roles/run.invoker` can call the endpoint. A mobile client still needs an identity flow that can obtain a Google-signed ID token for Cloud Run; do not embed a service account key or shared project credential in the APK.
