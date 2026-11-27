# Step 6: Continuous Integration with Jenkins

## Overview

This step delivers one Jenkins pipeline per microservice (frontend, auth-service, roadmap-service). Every pipeline builds the container image, scans it, pushes it to the registry, removes it from the build node and then updates the Kubernetes manifest in Git. The pipelines share their logic through a Jenkins Shared Library, so each `Jenkinsfile` only declares the service name and calls the shared steps.

Jenkins does not deploy to the cluster. It only changes the `image:` line in `k8s/` and pushes the commit. Applying the change to the cluster is the job of ArgoCD in Step 7, which keeps Git as the single source of truth.

The Jenkins server is the EC2 instance provisioned with Terraform (Step 3) and configured with Ansible (Step 4): Java, Jenkins, Docker and Trivy are already installed on it. As in the previous steps, the registry and the cluster are the ones emulated by **Floci**.

### Objectives

- Provide a pipeline for each microservice.
- Implement the stages Build Image, Scan Image, Push Image, Delete Image Locally, Update Manifests and Push Manifests.
- Put the reusable logic in a Shared Library (`vars/`).
- Fail the build when the image contains fixable CRITICAL vulnerabilities.
- Keep deployment out of Jenkins and leave it to GitOps.

### Requirement Mapping

| Requirement | Implementation |
|---|---|
| Jenkins pipeline for each microservice | `app/frontend/Jenkinsfile`, `app/auth-service/Jenkinsfile`, `app/roadmap-service/Jenkinsfile` |
| Stages: Build, Scan, Push, Delete Image Locally, Update Manifests, Push Manifests | One stage each, implemented as steps in the Shared Library |
| Use Shared Library | `vars/` directory, loaded by the Jenkinsfiles with `@Library` |

## Tools and Technologies

| Tool | Version | Purpose |
|---|---|---|
| Jenkins | `<jenkins-version>` | Pipeline execution |
| Docker | Docker Engine | Image build, tag, push and removal |
| Trivy | 0.71.2 (pinned image) | Vulnerability scanning |
| Git | n/a | Manifest update and push |
| Floci ECR | 2.1.0 | Registry at `000000000000.dkr.ecr.us-east-1.localhost:4566` |

## Architecture

```
 Developer
    |  git push
    v
 +-----------+   webhook / poll   +-------------------------------------+
 |  GitHub   |------------------->|  Jenkins pipeline (per service)     |
 |  repo     |                    |                                     |
 |           |                    |  1. Build Image                     |
 |           |                    |  2. Scan Image (Trivy)              |
 |           |                    |  3. Push Image ---------> ECR       |
 |           |                    |  4. Delete Image Locally            |
 |           |<-------------------|  5. Update Manifests (k8s/*.yaml)   |
 |           |   6. Push Manifests|                                     |
 +-----+-----+                    +-------------------------------------+
       |
       | watched by ArgoCD (Step 7)
       v
    EKS cluster
```

## Repository Structure

```
CloudDevOpsProject/
├── app/
│   ├── frontend/
│   │   ├── Dockerfile
│   │   └── Jenkinsfile
│   ├── auth-service/
│   │   ├── Dockerfile
│   │   └── Jenkinsfile
│   └── roadmap-service/
│       ├── Dockerfile
│       └── Jenkinsfile
├── vars/
│   ├── buildImage.groovy
│   ├── scanImage.groovy
│   ├── pushImage.groovy
│   ├── deleteImage.groovy
│   ├── updateManifests.groovy
│   └── pushManifests.groovy
└── k8s/                      # Manifests edited by the pipeline
```

> Adjust the file names under `vars/` to match the repository.

## Prerequisites

- The Jenkins server from Steps 3 and 4, with Docker and Trivy installed.
- A Jenkins node that can reach a Docker daemon.
- The Shared Library registered in Jenkins (see Step 2 below).
- A GitHub personal access token with write access to the repository.
- The registry reachable from the build node.

## Step 1: Pipeline Stages

Every pipeline runs the same six stages in order:

| # | Stage | What it does |
|---|---|---|
| 1 | Build Image | Builds `app/<service>` with its Dockerfile and tags it `<registry>/ivolve/<service>:<tag>` |
| 2 | Scan Image | Scans the image with Trivy and fails on fixable CRITICAL vulnerabilities |
| 3 | Push Image | Logs in to the registry and pushes the image |
| 4 | Delete Image Locally | Removes the image from the build node to free disk space |
| 5 | Update Manifests | Replaces the `image:` line of the service in `k8s/` with the new tag |
| 6 | Push Manifests | Commits the change and pushes it to `main` |

Design notes:

- **Image tag:** the tag is made of the Jenkins build number and the short commit hash (`<build-number>-<short-sha>`), so every image can be traced to a build and a commit.
- **Quality gate:** the scan fails the build only for CRITICAL vulnerabilities that have a fix available. This blocks real risks without breaking the build on issues nobody can fix yet.
- **Pinned scanner:** Trivy runs from an image with a fixed version (`0.71.2`) so that scan results are reproducible and a new release cannot change the behavior of the pipeline unexpectedly.
- **Optional cluster import:** on Floci the cluster cannot pull from the emulated registry (Docker Desktop cannot resolve `*.localhost`), so an optional stage loads the image into the k3s node. This stage is not needed on real AWS, where the nodes pull from ECR.
- **No deployment from Jenkins:** the pipeline has no access to the cluster. It only writes to Git.
- **Loop protection:** the manifest commit is pushed by the pipeline itself, so the job must not be triggered again by that commit. `<describe how: commit message filter / path filter / skip-CI>`.

## Step 2: Shared Library

All the logic lives in the `vars/` directory. Each file defines one global step that every pipeline calls.

| Step | File | Parameters |
|---|---|---|
| Build Image | `vars/buildImage.groovy` | `<image name, tag, context>` |
| Scan Image | `vars/scanImage.groovy` | `<image name, tag, severity>` |
| Push Image | `vars/pushImage.groovy` | `<image name, tag, registry>` |
| Delete Image Locally | `vars/deleteImage.groovy` | `<image name, tag>` |
| Update Manifests | `vars/updateManifests.groovy` | `<manifest path, image name, tag>` |
| Push Manifests | `vars/pushManifests.groovy` | `<repo URL, branch, credentials id>` |

Register the library in Jenkins:

1. Open **Manage Jenkins > System > Global Trusted Pipeline Libraries**.
2. Add a library named `<library-name>`.
3. Default version: `main`.
4. Retrieval method: Modern SCM, Git, repository `https://github.com/Rewan0/CloudDevOpsProject.git`.

Because the library is stored in the same repository as the application, `vars/` sits at the repository root, which is where Jenkins looks for global steps.

## Step 3: Jenkinsfile

Each microservice has a short `Jenkinsfile` that only passes its own values to the shared steps. This is the pattern for the frontend:

```groovy
@Library('<library-name>') _

pipeline {
    agent any
    environment {
        SERVICE  = 'frontend'
        REGISTRY = '000000000000.dkr.ecr.us-east-1.localhost:4566'
    }
    stages {
        stage('Build Image')          { steps { buildImage(...) } }
        stage('Scan Image')           { steps { scanImage(...) } }
        stage('Push Image')           { steps { pushImage(...) } }
        stage('Delete Image Locally') { steps { deleteImage(...) } }
        stage('Update Manifests')     { steps { updateManifests(...) } }
        stage('Push Manifests')       { steps { pushManifests(...) } }
    }
}
```

| Service | Jenkinsfile | Image | Manifest |
|---|---|---|---|
| frontend | `app/frontend/Jenkinsfile` | `ivolve/frontend` | `k8s/08-frontend.yaml` |
| auth-service | `app/auth-service/Jenkinsfile` | `ivolve/auth-service` | `k8s/06-auth-service.yaml` |
| roadmap-service | `app/roadmap-service/Jenkinsfile` | `ivolve/roadmap-service` | `k8s/07-roadmap-service.yaml` |

## Step 4: Jenkins Configuration

1. **Credentials:** add the GitHub token as a credential of kind *Username with password* (or *Secret text*) with the id `<github-credentials-id>`. The token is stored in Jenkins and never written in the repository or in the Jenkinsfiles.
2. **Jobs:** create one Pipeline job per microservice. Choose *Pipeline script from SCM*, repository `https://github.com/Rewan0/CloudDevOpsProject.git`, branch `main`, and set **Script Path** to `app/<service>/Jenkinsfile`.
3. **Build node:** run the jobs on a node that has access to a Docker daemon.

Security note: a pipeline that uses the Docker socket has root-equivalent access to the build host. This is acceptable for a training environment. Production pipelines should use isolated build agents or daemonless builders.

## Step 5: Run the Pipelines

Run each job with **Build Now** (or push a change under `app/<service>/`).

```bash
# After a successful run, check what the pipeline changed in Git
git pull origin main
git log --oneline -3
grep -n "image:" k8s/08-frontend.yaml
```

## Validation

| Check | Expected result |
|---|---|
| Jenkins job | All six stages are green for each of the three services |
| Scan Image | Trivy report generated, no fixable CRITICAL vulnerability |
| Registry | The new tag exists in `ivolve/<service>` |
| Build node | `docker images` no longer lists the built image |
| `grep -n "image:" k8s/<manifest>` | The tag is the new `<build-number>-<short-sha>` instead of `v1` |
| `git log` | A commit made by the pipeline that changes only the `image:` line |
| Cluster | Unchanged until ArgoCD syncs (Step 7) |

Registry check on Floci:

```bash
source ~/floci.env
aws ecr describe-images --repository-name ivolve/frontend \
  --query "imageDetails[].imageTags" --output json
```

<img width="2556" height="1374" alt="image" src="https://github.com/user-attachments/assets/aa277970-e4bd-4cce-bcff-354d234e2453" />
<img width="1221" height="166" alt="image" src="https://github.com/user-attachments/assets/3c32ccba-b14d-43dd-9411-f6c2a48e6f02" />
<img width="2548" height="1363" alt="image" src="https://github.com/user-attachments/assets/6d77b1ec-8195-4bbb-a9ac-de90934d5c5f" />

## Floci Compatibility Notes

| Area | Behavior on Floci | Handling |
|---|---|---|
| Registry host | `*.localhost` is not resolvable from Docker Desktop | The image is loaded into the k3s node through an optional pipeline stage |
| Pull on the node | Worker nodes are not real EC2 instances | On AWS the node role pulls from ECR (`AmazonEC2ContainerRegistryReadOnly`) and the optional stage is skipped |
| Jenkins service | No systemd in the instance container; Jenkins is started directly | On AWS Jenkins runs as a systemd service |

## Troubleshooting

| Problem | Cause and fix |
|---|---|
| `docker: permission denied` in a stage | The Jenkins user is not in the `docker` group; add it and restart Jenkins |
| Trivy fails the build | A fixable CRITICAL vulnerability was found; update the base image or the dependency, then rebuild |
| `git push` is rejected | The credential has no write access, or `main` moved; check the token scope and pull before pushing |
| The pipeline triggers itself in a loop | The manifest commit re-triggers the job; filter the pipeline's own commits |
| Image cannot be pulled by the cluster on Floci | Run the optional import stage, or load the image into the node manually |

## Conclusion

The continuous integration layer is in place: three pipelines that share one library, build and scan every image, push it to the registry, clean the build node and record the new image tag in Git. Jenkins never touches the cluster, so the repository remains the single source of truth. The updated manifests in `k8s/` are the input for the next step, where ArgoCD detects the new revision and synchronizes it to the `ivolve` namespace.
