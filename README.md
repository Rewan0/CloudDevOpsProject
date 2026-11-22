# CloudDevOpsProject

An end-to-end DevOps project that takes a microservices web application from source code to a running Kubernetes deployment, using containers, infrastructure as code, configuration management and GitOps-oriented delivery.

## Overview

The application is a small microservices system: users register and log in, and then see a DevOps roadmap page. The project builds everything around it:

- The application is containerized and runs locally with Docker Compose.
- The cloud infrastructure (network, Jenkins server, EKS cluster, container registry) is defined with Terraform modules and a remote state backend.
- The Jenkins server is configured with Ansible roles and a dynamic inventory.
- The application is deployed on Kubernetes with Deployments, a StatefulSet, Services, a ConfigMap, a Secret, a StorageClass and an Ingress.
- A Jenkins pipeline per microservice and an ArgoCD application complete the delivery workflow (see the status table).

### Scope of the Environment

The project was developed without a real AWS account. All AWS resources are provisioned and validated against **Floci**, a local AWS emulator that exposes the real AWS APIs on `http://localhost:4566`. The Terraform code uses the standard `hashicorp/aws` provider with a single switch (`use_floci`) between the emulator and real AWS, and the Ansible project has one inventory per environment. The code was not executed against a real AWS account, and the places where the emulator behaves differently from AWS are listed in the Environment Notes section.

## Project Status

| Step | Requirement | Status | Documentation |
|---|---|---|---|
| 1 | GitHub repository setup | Completed | This file |
| 2 | Containerization with Docker Compose | Completed and verified locally | This file |
| 3 | Infrastructure provisioning with Terraform | Completed, applied on Floci, idempotent | `terraform/README.md` |
| 4 | Configuration management with Ansible | Completed, applied on Floci, idempotent | `ansible/README.md` |
| 5 | Container orchestration with Kubernetes | Completed, applied on the Floci k3s cluster | `k8s/README.md` |
| 6 | Continuous integration with Jenkins | In progress | Section "Step 6" |
| 7 | Continuous deployment with ArgoCD | Planned | Section "Step 7" |
| 8 | Documentation | This document | This file |

## Tools and Technologies

| Area | Tool | Version used |
|---|---|---|
| Containers | Docker, Docker Compose | Docker Engine 29 |
| Infrastructure as code | Terraform, `hashicorp/aws` provider | 1.17.2, 6.73.0 |
| AWS emulation | Floci | 2.1.0 |
| Configuration management | Ansible core, `amazon.aws` collection | 2.20.1 |
| Orchestration | Kubernetes (k3s behind the emulated EKS), kubectl | v1.34.1 |
| Package management | Helm | 4.3.2 |
| Ingress | Traefik | v3.7.19 |
| CI | Jenkins, Trivy | Trivy 0.71.2 |
| CD | ArgoCD | Planned |
| Application | Node.js (Express, EJS), Python (Flask), Java (Spring Boot), MySQL 8.0 | See below |

## Application

| Service | Technology | Port | Responsibility |
|---|---|---|---|
| frontend | Node.js, Express, EJS | 3000 | Web interface and calls to the backend services |
| auth-service | Python, Flask | 5000 | Registration and login, the only service that talks to the database |
| roadmap-service | Java, Spring Boot | 8080 | Roadmap data |
| MySQL | MySQL 8.0 | 3306 | User accounts |

The application source comes from the iVolve training repository. The technologies listed above were taken from the Dockerfiles and the code, and they differ from the upstream description in two places: the authentication service is written in Python and the roadmap service in Java.

Environment variables read by the services:

| Service | Variables |
|---|---|
| frontend | `AUTH_SERVICE_URL`, `ROADMAP_SERVICE_URL`, `SESSION_SECRET` |
| auth-service | `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD` |
| MySQL | `MYSQL_ROOT_PASSWORD`, `MYSQL_DATABASE`, `MYSQL_USER`, `MYSQL_PASSWORD` |

## Architecture

### Delivery Workflow

```
 Developer
    |  git push
    v
 +-----------+     +------------------------------------------+
 |  GitHub   |<----|  Jenkins pipeline (per microservice)    |   Step 6
 |  repo     |     |  Build -> Scan -> Push -> Cleanup ->     |
 +-----+-----+     |  Update manifests -> Push manifests      |
       |           +------------------+-----------------------+
       |                              | image
       |                              v
       |                     +-----------------+
       |                     |  ECR registry   |
       |                     +--------+--------+
       | watches                      | pulls
       v                              v
 +-----------+   syncs   +--------------------------------+
 |  ArgoCD   |---------->|  EKS cluster (namespace ivolve)|   Step 7 / Step 5
 +-----------+           +--------------------------------+

 Terraform (Step 3) builds the network, Jenkins server, EKS and ECR.
 Ansible (Step 4) configures the Jenkins server.
```

### Cloud Infrastructure

```
                         VPC 10.0.0.0/16
 +-----------------------------------------------------------------+
 |   us-east-1a                          us-east-1b                |
 |  +-------------------------+         +-------------------------+|
 |  | Public  10.0.1.0/24     |         | Public  10.0.2.0/24     ||
 |  |  - Jenkins EC2          |         |                         ||
 |  |  - NAT Gateway          |         |                         ||
 |  +------------+------------+         +-------------------------+|
 |               | Route: 0.0.0.0/0 -> Internet Gateway            |
 |  +------------+------------+         +-------------------------+|
 |  | Private 10.0.11.0/24    |         | Private 10.0.12.0/24    ||
 |  |  - EKS worker node      |         |  - EKS worker node      ||
 |  +-------------------------+         +-------------------------+|
 |               Route: 0.0.0.0/0 -> NAT Gateway                   |
 +-----------------------------------------------------------------+

 ECR: ivolve/frontend, ivolve/auth-service, ivolve/roadmap-service
 State: S3 bucket ivolve-tfstate + DynamoDB table tflock
```

### Application on Kubernetes

```
                      Ingress (traefik) ivolve.local
                                |
                         Service frontend :80
                                |
                      Deployment frontend (2 replicas)
                        |                        |
          Service auth-service :5000     Service roadmap-service :8080
                        |                        |
       Deployment auth-service (2)      Deployment roadmap-service (2)
                        |
              Headless Service mysql
                        |
              StatefulSet mysql (mysql-0)
                        |
              PVC data-mysql-0 -> StorageClass ivolve-local
```

## Repository Structure

```
CloudDevOpsProject/
├── app/
│   ├── frontend/             # Node.js service with its Dockerfile
│   ├── auth-service/         # Python service with its Dockerfile
│   └── roadmap-service/      # Java service with its Dockerfile
├── docker-compose.yml        # Local run with the database
├── .env.example              # Variable names for docker-compose
├── terraform/                # Step 3: modules network, server, eks, ecr
├── ansible/                  # Step 4: inventories, playbooks, roles
├── k8s/                      # Step 5: Kubernetes manifests
└── README.md
```

Directories for the Jenkinsfiles, the shared library (`vars/`) and the ArgoCD application are added in Steps 6 and 7.

## Prerequisites

| Tool | Purpose |
|---|---|
| Docker and Docker Compose | Local run, image builds, Floci |
| Floci (running and healthy) | Local AWS emulator |
| Terraform 1.6 or later | Infrastructure |
| AWS CLI | Backend bootstrap and verification |
| Ansible, `boto3`, `botocore` | Configuration management and dynamic inventory |
| kubectl and Helm | Kubernetes access and the ingress controller |
| An SSH key pair | Access to the Jenkins server |

Environment variables used for every AWS CLI, Terraform and Ansible command against the emulator (kept in `~/floci.env`, outside the repository):

```bash
export AWS_ENDPOINT_URL=http://localhost:4566
export AWS_DEFAULT_REGION=us-east-1
export AWS_ACCESS_KEY_ID=test
export AWS_SECRET_ACCESS_KEY=test
export AWS_PAGER=""
```

Check that the emulator is running:

```bash
curl -s http://localhost:4566/_floci/health
```

## Step 1: GitHub Repository

The repository `CloudDevOpsProject` holds the application sources, the infrastructure code, the manifests and the documentation. The sources of the three microservices are placed under `app/`, each with its own Dockerfile.

```bash
git clone https://github.com/Rewan0/CloudDevOpsProject.git
cd CloudDevOpsProject
```

Files that must never be committed are excluded in `.gitignore`: the `.env` file, Terraform state and plan files, `*.tfvars` and private keys.

## Step 2: Containerization with Docker Compose

`docker-compose.yml` builds the three services and starts MySQL on a private network. The database has a health check, and the authentication service starts only when the database is healthy. The data is kept in a named volume.

```bash
cp .env.example .env        # then fill in the values
docker compose up -d --build
docker compose ps
```

Open `http://localhost:3000`, create an account and log in. The roadmap page appears after a successful login.

| Check | Expected result |
|---|---|
| `docker compose ps` | MySQL healthy, the other three services running |
| Browser | Sign up and log in work, the roadmap page is displayed |
| Database | The new user appears in the `users` table |

<img width="1706" height="607" alt="Screenshot 2026-11-17 115715" src="https://github.com/user-attachments/assets/c34a567d-e81f-475f-9108-c6ba536db998" />
<img width="1315" height="132" alt="Screenshot 2026-11-17 124414" src="https://github.com/user-attachments/assets/1dd3a65c-3b7f-4461-9db7-b578887f5acb" />

## Step 3: Infrastructure with Terraform

Details: `terraform/README.md`.

Four modules provision 35 resources, and the Terraform state is stored in an S3 bucket with a DynamoDB lock table.

| Module | Resources |
|---|---|
| network | VPC, two public and two private subnets across two Availability Zones, Internet Gateway, NAT Gateway, route tables, Network ACLs (18 resources) |
| ecr | One repository per microservice with scan on push, encryption and a lifecycle policy (6 resources) |
| server | Jenkins EC2 instance, Security Group, key pair (3 resources) |
| eks | EKS cluster, IAM roles and a managed node group with two nodes in the private subnets (8 resources) |

```bash
# One-time backend bootstrap
source ~/floci.env
aws s3 mb s3://ivolve-tfstate
aws dynamodb create-table --table-name tflock \
  --attribute-definitions AttributeName=LockID,AttributeType=S \
  --key-schema AttributeName=LockID,KeyType=HASH \
  --billing-mode PAY_PER_REQUEST

# Provision
cd terraform
cat > terraform.tfvars << 'EOF'
admin_cidr = "<your-public-ip>/32"
ami_id     = "ami-ubuntu2204"
EOF
terraform init -backend-config=backend-floci.hcl
terraform plan -out=tfplan
terraform apply tfplan
terraform plan          # No changes
```

<img width="1707" height="1019" alt="image" src="https://github.com/user-attachments/assets/07be9dec-c5d3-47fe-9138-96fa1bb238ab" />

## Step 4: Configuration with Ansible

Details: `ansible/README.md`.

The playbook configures the Jenkins server with five roles (`common`, `java`, `docker`, `jenkins`, `trivy`). The target is discovered by a dynamic inventory (`amazon.aws.aws_ec2`) that selects running instances tagged `Role=jenkins`, and a second run reports no changes.

```bash
cd ansible
ansible-galaxy collection install -r requirements.yml
source ~/floci.env
ansible-inventory --graph
ansible-playbook site.yml
ansible-playbook site.yml      # changed=0
ansible-playbook verify.yml
```

<img width="1663" height="545" alt="image" src="https://github.com/user-attachments/assets/727bdaa6-53bd-466d-94a4-d7c927fa6a7f" />

## Step 5: Kubernetes Deployment

Details: `k8s/README.md`.

| Requirement | Manifest |
|---|---|
| Namespace | `00-namespace.yaml` |
| ConfigMap and Secret | `01-configmap.yaml`, `02-secret.yaml` |
| StorageClass | `03-storage.yaml` (`aws/storageclass-ebs.yaml` for AWS) |
| Headless Service and StatefulSet for the database | `04-mysql-headless-service.yaml`, `05-mysql-statefulset.yaml` |
| Deployment and Service per microservice | `06-auth-service.yaml`, `07-roadmap-service.yaml`, `08-frontend.yaml` |
| Ingress for the frontend | `09-ingress.yaml` |

```bash
# Cluster access (an IAM user and access key are created on the emulator)
aws iam create-user --user-name ivolve-admin
aws iam create-access-key --user-name ivolve-admin   # store the key outside the repository
aws eks update-kubeconfig --name ivolve-eks

# Application images
REG=000000000000.dkr.ecr.us-east-1.localhost:4566
for s in frontend auth-service roadmap-service; do
  docker build -t $REG/ivolve/$s:v1 app/$s
  docker save --platform linux/amd64 $REG/ivolve/$s:v1 | \
    docker exec -i floci-eks-ivolve-eks ctr --address /run/k3s/containerd/containerd.sock -n k8s.io images import -
done

# Ingress controller
helm repo add traefik https://traefik.github.io/charts
helm upgrade --install traefik traefik/traefik \
  --namespace traefik --create-namespace --set service.spec.type=ClusterIP

# Application
kubectl apply -f k8s/
kubectl -n ivolve get pods,pvc,ingress
kubectl -n ivolve port-forward svc/frontend 8081:80
```

| Check | Expected result |
|---|---|
| Pods | `mysql-0` and six application pods `1/1 Running` |
| PVC `data-mysql-0` | Bound |
| Ingress | Class `traefik`, host `ivolve.local` |
| Application | Sign up and log in through `http://localhost:8081` |
| Persistence | After `kubectl delete pod mysql-0`, the pod is recreated and the user is still stored |

<img width="1386" height="905" alt="image" src="https://github.com/user-attachments/assets/181fb826-9f02-49f8-b8a2-87da0f883b08" />

## Step 6: Continuous Integration with Jenkins

**Status: in progress.** This section is completed when the pipelines are committed.

Requirement: one pipeline per microservice, using a shared library, with the stages Build Image, Scan Image, Push Image, Delete Image Locally, Update Manifests and Push Manifests.

Planned design:

| Item | Design |
|---|---|
| Pipelines | One `Jenkinsfile` per service in `app/<service>/` |
| Shared library | Reusable steps in `vars/` (build, scan, push, delete image, update manifests, push manifests) |
| Image scan | Trivy, with a quality gate on fixable CRITICAL vulnerabilities |
| Image tag | Build number and short commit hash |
| Manifest update | The pipeline edits the `image:` line of the service manifest in `k8s/` and pushes the commit; Jenkins does not deploy to the cluster |
| Credentials | A GitHub token stored in the Jenkins credentials store |
| Build node | A node that has access to a Docker daemon |

Deliverables to add: the three `Jenkinsfile` files, the `vars/` directory, screenshots of the successful pipeline runs and the Trivy report.

## Step 7: Continuous Deployment with ArgoCD

**Status: in progress.** This section is completed when the application is committed.

Requirement: an ArgoCD Application that synchronizes the cluster with the repository.

Planned design:

| Item | Design |
|---|---|
| Source | This repository, path `k8s/`, branch `main` |
| Destination | The `ivolve` namespace of the EKS cluster |
| Sync policy | Automated, with prune and self-heal enabled |
| Release flow | A pipeline run changes an image tag in `k8s/`, and ArgoCD applies the new revision |

Deliverables to add: `argocd/application.yaml`, a screenshot of the application in the Synced and Healthy state, and the result of a pipeline-triggered update.

## Security Considerations

| Area | Measure |
|---|---|
| Network | Worker nodes in private subnets, reachable to the internet only through the NAT Gateway; Network ACLs on both subnet tiers |
| Access | SSH, the Jenkins port and the EKS public API endpoint restricted to a single administrator address through the `admin_cidr` variable |
| Server | IMDSv2 required, encrypted root volume, key pair imported without storing the private key |
| Registry | Scan on push, encryption and a lifecycle policy on every repository |
| IAM | Separate roles for the cluster and the nodes, with the node role limited to the managed worker, CNI and ECR read-only policies |
| Secrets | The repository holds only development placeholders; real values belong in a secret manager (Sealed Secrets, External Secrets or SOPS). `.env`, `*.tfvars`, keys and Terraform state are excluded from Git |
| Supply chain | Image scanning in the pipeline design; the ingress controller is Traefik because ingress-nginx is no longer maintained |
| Build host | A pipeline that can use the Docker socket has root-equivalent access to the host; production pipelines use isolated build agents or daemonless builders |

## Environment Notes

| Area | Floci | AWS |
|---|---|---|
| Account | None required | Required |
| Nodes | One k3s node; the node group of two nodes is recorded as metadata | Two worker nodes in private subnets |
| Kubernetes version | Cluster declared as 1.33; the k3s image reports v1.34.1 | As declared |
| Network ACL tags | Stored on the second apply | Stored at creation |
| EC2 root volume | Size and encryption not reported back; ignored in the lifecycle | Applied at creation |
| SSH | User `root` through a forwarded port | User `ubuntu` on port 22 |
| Service manager | No systemd in the instance container; Jenkins is started directly and the Docker daemon is not started | systemd |
| Storage | local-path provisioner | EBS CSI driver |
| Images | Docker Desktop cannot resolve `*.localhost`, so images are loaded into the node | Pulled from ECR |
| Ingress | Traefik behind a port-forward | Behind a cloud load balancer |

## Known Limitations

- The infrastructure code has not been executed against a real AWS account. The NAT Gateway and the EKS control plane are billed hourly on AWS.
- A single NAT Gateway is used to limit cost; production uses one per Availability Zone.
- Kubernetes probes use TCP checks because the health endpoints of the services were not confirmed.
- The Secret manifest contains development placeholders.
- Steps 6 and 7 are not complete in this version of the documentation.

## Cleanup

```bash
kubectl delete -f k8s/
cd terraform && terraform destroy
docker compose down -v
```

The state bucket and the lock table are created outside Terraform and are removed separately.

## Conclusion

The project covers the full path from source code to a running Kubernetes deployment: a containerized microservices application, a multi-AZ network with a private worker tier, an EKS cluster and a container registry defined as Terraform modules with a remote locked state, a Jenkins server configured through Ansible roles and a dynamic inventory, and a Kubernetes deployment with stateful storage, externalized configuration and an ingress. Each stage is idempotent and documented with its verification commands. The remaining work is the continuous integration pipelines and the ArgoCD application, which connect the repository to the cluster so that a code change reaches the deployment through Git.
