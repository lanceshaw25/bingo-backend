# Bingo Portfolio Project — Cloud Deployment Plan

## Project Overview

I'm building a multiplayer Bingo application as a portfolio project to demonstrate and strengthen my Java backend, Spring Boot, Kafka, and React experience.

The project is organized into separate Git repositories:

- `bingo-backend` — Java / Spring Boot backend, game logic, REST APIs, Kafka integration, and WebSocket communication.
- `bingo-frontend` — React frontend for players.
- `bingo-lancebot` — Separate Java application that acts as an automated Bingo player. It will eventually have an optional JavaFX UI.
- `bingo-infrastructure` — Infrastructure-as-code configurations for cloud deployments.

The backend owns the authoritative game state and rules. Kafka handles backend events, and the backend distributes relevant events to connected clients over WebSockets. Neither the browser nor the bot connects directly to Kafka.

## Current Plan: AWS First, with CDK

**Status (December 2026): paused.** The app is containerized and checked locally (step 1 below). Further AWS work waits until I've worked through more of the Udemy course "Claude Code for AWS: AI-Native Cloud & DevOps Engineering", which covers the same tools (AWS MCP, CDK, GitHub Actions, CloudWatch). The steps follow the course as it reaches each tool.

The order changed: AWS comes first, because the course makes it the best learning path. It is still a temporary deployment: up while learning, then torn down. Azure, OCI, and GCP remain options for a cheaper long-running demo, using Terraform (see [Other Clouds](#other-clouds-later)).

### Architecture

```
Browser ─HTTPS─▶ CloudFront (xxxx.cloudfront.net)
                  ├─ /*            → S3 bucket (private): the built React app
                  └─ /api/*, /ws   → ALB (HTTP, reachable only from CloudFront) → ECS Fargate (backend, 1 task)
                                                                                   └─ 9092 → EC2 t4g.small running Kafka
```

- **One address for everything.** The page, REST API, and WebSocket all come from the CloudFront address, so the browser makes no cross-origin requests. CloudFront also provides HTTPS without a domain of my own, so no ACM certificate or DNS is needed. The backend still checks the WebSocket's `Origin`, so it is given `BINGO_WEB_ALLOWEDORIGINS=https://<distribution domain>`.
- **Exactly one backend task.** Games live in memory, so two tasks would split them. Deploys stop the old task before starting the new one; a deploy loses the games in progress, as a restart does locally.
- **Kafka on a small EC2 instance** (the same `apache/kafka` image as `compose.yaml`), reachable only from the backend. Shell access through SSM Session Manager, with no SSH keys.
- **No NAT gateway** (about $33/month): public subnets only, with security groups admitting only the load balancer (to the backend), the backend (to Kafka), and CloudFront (to the load balancer).
- **ARM64 (Graviton)** for Fargate and EC2, as it is cheaper.
- **Rough cost** in us-west-2: about $55–60/month, or $2/day while it is up. Most of it is the load balancer, public IPv4 addresses, Fargate, and the EC2 instance.

### Steps

0. **Account and safety:** AWS CLI v2, IAM Identity Center (SSO) login instead of the root user, an AWS Budget with email alerts (created by hand so it outlives teardowns), and `cdk bootstrap`. Create the `bingo-infrastructure` repository.
1. **Make the app deployable** — *done, local only*:
   - `bingo-backend/Dockerfile` builds the container image; `/actuator/health` is the load balancer's health check; settings come from environment variables (`SPRING_KAFKA_BOOTSTRAP_SERVERS`, `BINGO_WEB_ALLOWEDORIGINS`).
   - The frontend builds with `VITE_BINGO_URL=` (empty) to use the page's own address.
   - `bingo-backend/compose.prod.yaml` runs the image, Kafka, and nginx standing in for CloudFront, on `http://localhost:8088`.
2. **CDK app** in `bingo-infrastructure/aws` (TypeScript): VPC, Kafka EC2, ECR, ECS Fargate, ALB, S3, CloudFront, log groups. Everything is destroyable with `cdk destroy`. Assertion tests for the security rules.
3. **First deploy by hand:** `cdk deploy`, push the image, upload the frontend, and play a game at the CloudFront address.
4. **GitHub Actions:** GitHub OIDC roles (no stored AWS keys), one per repository, limited to what it deploys. Backend: test, build the ARM64 image, push, redeploy. Frontend: test, build, upload, invalidate the CloudFront cache. Infrastructure: synth and tests; `cdk deploy` stays manual.
5. **Observability:** CloudWatch Logs and Logs Insights queries, alarms on unhealthy hosts and 5xx errors, the AWS MCP server in Claude Code, and ECS Exec.
6. **Document and tear down:** a README in `bingo-infrastructure`, then `cdk destroy` and a check for leftover billable resources.

Before deploying, fix the game screen's handling of a game that no longer exists (see Known issues in [DEVELOPMENT.md](DEVELOPMENT.md#known-issues)): every deploy restarts the backend and loses its games.

## Other Clouds (Later)

The original plan, kept for the follow-up: evaluate Azure and OCI (and possibly GCP) for an affordable, longer-running demo, with Terraform as the infrastructure as code.

Rather than committing immediately to OCI, evaluate Azure first. I've never used an Azure free trial, and Azure is a major enterprise cloud platform that would be valuable to learn.

### Azure or OCI

Evaluate the free and low-cost options available through both platforms.

**Azure is worth investigating first:**

- Azure free account offers an introductory credit for eligible new customers.
- Azure Container Apps could host the Spring Boot backend.
- Azure Static Web Apps could host the React frontend.
- A small Linux VM could host a self-managed Kafka broker.
- Investigate networking, persistent storage, and ongoing costs.

**OCI remains a good alternative:**

- Oracle Cloud Infrastructure offers an Always Free tier with VM resources.
- A Spring Boot backend and self-managed Kafka broker could initially run on the same VM.
- React frontend could be hosted through Cloudflare Pages.
- This is a practical option for an affordable, persistent public demo.

The priority is getting the application working reliably, not building an elaborate production infrastructure.

### AWS — Temporary Hands-On Deployment (Original Notes)

The original AWS notes, now superseded by [Current Plan](#current-plan-aws-first-with-cdk) above. Deploy to AWS to gain practical, demonstrable AWS experience.

This is intended to be a temporary learning exercise, not necessarily the permanent hosting environment.

Proposed AWS architecture:

- **ECS / Fargate:** Run the Spring Boot backend.
- **ECR:** Store container images.
- **EC2:** Host a self-managed Kafka broker to avoid the expense of Amazon MSK.
- **VPC:** Network isolation and connectivity.
- **Security Groups:** Control traffic between the load balancer, backend, and Kafka.
- **Application Load Balancer:** Route API and WebSocket traffic.
- **ACM:** Manage HTTPS certificates.
- **CloudWatch:** Logging and monitoring.
- **IAM:** Service roles and permissions.
- **GitHub Actions:** CI/CD pipelines.
- **Terraform or AWS CDK:** Infrastructure as code.

I have previously worked with AWS services and concepts including ECS/Fargate, VPCs, security groups, and GitHub Actions. ACM is less familiar, and infrastructure as code would be a useful area to develop further.

### AWS Cost Strategy

Amazon MSK Serverless is too expensive for this small project. A self-managed Kafka broker on a small EC2 instance is the preferred approach.

The AWS deployment should be temporary:

1. Provision the infrastructure using infrastructure as code.
2. Deploy the application and configure the services.
3. Work through networking, security, HTTPS, logging, and CI/CD.
4. Verify that the application works.
5. Document the architecture and deployment process.
6. Tear down the AWS resources to stop ongoing charges.

Be particularly careful about resources that can continue generating charges, including EC2, EBS volumes, load balancers, NAT Gateways, public IPv4 addresses, and data transfer. Verify resource deletion and billing after teardown.

The goal is to gain real AWS deployment experience without paying to host the application there indefinitely.

## Infrastructure as Code

Use AWS CDK in TypeScript for AWS: it is what the course teaches, and TypeScript is CDK's most widely used language. Use Terraform for Azure, OCI, or GCP later; it works across clouds.

Avoid building the infrastructure entirely by hand. Manual configuration is error-prone and difficult to reproduce.

Keep the infrastructure definitions in the `bingo-infrastructure` repository, with a folder per cloud (`aws/` first).

## Portfolio and Resume Value

The project should provide demonstrable experience with:

- Java and Spring Boot backend development.
- Kafka event-driven architecture.
- REST APIs and WebSockets.
- React frontend development.
- Docker and container deployment.
- AWS ECS/Fargate, ECR, EC2, VPC, security groups, ALB, IAM, ACM, and CloudWatch.
- GitHub Actions CI/CD.
- AWS CDK (TypeScript) and Terraform / infrastructure as code.
- Potentially Azure Container Apps, Static Web Apps, and Azure networking.
- Deploying the same application across different cloud environments.

Be accurate when describing the experience. These will be hands-on portfolio deployments, not operating a large-scale production system.

## Guiding Principles

- Build the application first.
- Use AWS as a temporary learning environment to gain practical cloud deployment experience, following the course.
- Evaluate Azure's free trial and OCI's Always Free offerings for a longer-running demo.
- Keep infrastructure definitions reproducible and version-controlled.
- Avoid unnecessary complexity and ongoing cloud costs.
- Document what was actually implemented and learned.
