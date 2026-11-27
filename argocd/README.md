# Step 7: Continuous Deployment with ArgoCD

## Overview

This step connects the repository to the cluster. ArgoCD runs inside the Kubernetes cluster, watches the `k8s/` directory of this repository and keeps the `ivolve` namespace identical to it. When a Jenkins pipeline (Step 6) commits a new image tag to a manifest, ArgoCD detects the new revision and applies it, so a release is a Git commit and the cluster is never changed by hand or by Jenkins.

This is the GitOps model: Git is the single source of truth, and the cluster follows it. Manual changes made directly on the cluster are reverted automatically (self-heal), and resources removed from Git are removed from the cluster (prune).

As in the previous steps, the cluster is the k3s cluster behind the emulated EKS on **Floci**.

### Objectives

- Install ArgoCD in the cluster.
- Define an ArgoCD Application that synchronizes `k8s/` into the `ivolve` namespace.
- Enable automated sync with prune and self-heal.
- Verify the full release flow: pipeline commit, ArgoCD sync, new image running.

### Requirement Mapping

| Requirement | Implementation |
|---|---|
| Configure ArgoCD to sync and deploy the app into the cluster | `argocd/application.yaml` |
| ArgoCD Application committed to the repository | `argocd/application.yaml` |

## Tools and Technologies

| Tool | Version | Purpose |
|---|---|---|
| ArgoCD | `<argocd-version>` | GitOps controller |
| kubectl | v1.34 | Installation and verification |
| Kubernetes | v1.34.1 (k3s) | Target cluster |

To get the installed version:

```bash
kubectl -n argocd get deploy argocd-server \
  -o jsonpath='{.spec.template.spec.containers[0].image}'; echo
```

## Architecture

```
 Jenkins pipeline (Step 6)
    |  commit: new image tag in k8s/<service>.yaml
    v
 +-----------+   polls main   +-----------------------------+
 |  GitHub   |<---------------|  ArgoCD (namespace argocd)  |
 |  repo     |   path: k8s/   |  Application: ivolve-app    |
 +-----------+                +--------------+--------------+
                                             | apply (automated, prune, self-heal)
                                             v
                              +-----------------------------+
                              |  Namespace ivolve           |
                              |  Deployments, StatefulSet,  |
                              |  Services, Ingress, ...     |
                              +-----------------------------+
```

## Repository Structure

```
argocd/
├── application.yaml     # The ArgoCD Application
└── README.md
```

## Prerequisites

- The cluster and the application from Step 5.
- Access to the cluster with `kubectl`.
- The CI pipelines from Step 6, which write the image tags to `k8s/`.
- The repository is public, so ArgoCD needs no credentials to read it.

On Floci, `kubectl` uses the kubeconfig of the k3s cluster (API at `https://localhost:6500`), see the Environment Notes.

## Step 1: Install ArgoCD

```bash
kubectl create namespace argocd
kubectl apply -n argocd --server-side --force-conflicts \
  -f https://raw.githubusercontent.com/argoproj/argo-cd/stable/manifests/install.yaml
kubectl -n argocd rollout status deploy/argocd-server
kubectl -n argocd get pods
```

`--server-side` is required because some ArgoCD CRDs are too large for a client-side apply. All the pods (`argocd-server`, `argocd-repo-server`, `argocd-application-controller`, `argocd-redis`, `argocd-dex-server`, `argocd-applicationset-controller`, `argocd-notifications-controller`) must be `Running`.

<img width="2560" height="1528" alt="image" src="https://github.com/user-attachments/assets/7cbee9de-6cb6-4d2a-8858-2bac74eef618" />
<img width="1225" height="238" alt="image" src="https://github.com/user-attachments/assets/3ab135b9-6e23-40ab-9937-5eb682e1a036" />

## Step 2: Access the UI

```bash
kubectl -n argocd port-forward svc/argocd-server 8082:443
```

Open `https://localhost:8082` (the certificate is self-signed). The user is `admin`. Read the initial password with:

```bash
kubectl -n argocd get secret argocd-initial-admin-secret \
  -o jsonpath="{.data.password}" | base64 -d; echo
```

Change the password after the first login (User Info, Update Password), then remove the initial secret:

```bash
kubectl -n argocd delete secret argocd-initial-admin-secret
```

The password is never stored in the repository.

## Step 3: The Application

`argocd/application.yaml`:

```yaml
apiVersion: argoproj.io/v1alpha1
kind: Application
metadata:
  name: ivolve-app
  namespace: argocd
spec:
  project: default
  source:
    repoURL: https://github.com/Rewan0/CloudDevOpsProject.git
    targetRevision: main
    path: k8s
  destination:
    server: https://kubernetes.default.svc
    namespace: ivolve
  syncPolicy:
    automated:
      prune: true
      selfHeal: true
    syncOptions:
      - CreateNamespace=true
```

| Field | Meaning |
|---|---|
| `source.repoURL`, `targetRevision` | The repository and the branch that ArgoCD watches |
| `source.path: k8s` | Only the manifests directly inside `k8s/` are applied; subdirectories such as `k8s/aws/` are not |
| `destination.server` | The cluster ArgoCD itself runs in |
| `destination.namespace` | The `ivolve` namespace |
| `automated` | Changes in Git are applied without a manual sync |
| `prune: true` | A resource deleted from Git is deleted from the cluster |
| `selfHeal: true` | A manual change on the cluster is reverted to the state in Git |
| `CreateNamespace=true` | The namespace is created if it does not exist |

## Step 4: Deploy the Application

```bash
kubectl apply -f argocd/application.yaml
kubectl -n argocd get applications
```

The first sync applied the namespace, the ConfigMap, the Secret, the StorageClass, the four Services, the three Deployments, the StatefulSet and the Ingress. The resources created manually in Step 5 were adopted because they use the same manifests, so the database and its data were not recreated.

<img width="1084" height="78" alt="image" src="https://github.com/user-attachments/assets/c7dd2170-1728-4983-9b89-b2abc0c57985" />
<img width="2551" height="1411" alt="image" src="https://github.com/user-attachments/assets/d1614697-f200-42ac-ac06-d7b720ed9141" />

## Step 5: Release Flow

A release does not touch the cluster directly:

1. A pipeline run builds, scans and pushes the image (Step 6).
2. The pipeline commits the new tag to the manifest, for example `ci(auth-service): deploy image 1-f410a30`.
3. ArgoCD detects the new revision on `main`.
4. ArgoCD applies the manifest and Kubernetes performs a rolling update.

ArgoCD checks the repository about every three minutes. To trigger a check immediately:

```bash
kubectl -n argocd annotate application ivolve-app \
  argocd.argoproj.io/refresh=hard --overwrite
```

Verify the running image:

```bash
kubectl -n ivolve get deploy -o wide
kubectl -n ivolve rollout status deploy/<service>
```

<img width="1944" height="312" alt="image" src="https://github.com/user-attachments/assets/7f668135-1113-4be2-8f32-d16c254f9aa4" />

## Step 6: Verify Self-Heal

A manual change on the cluster is reverted to match Git:

```bash
kubectl -n ivolve scale deploy frontend --replicas=1
kubectl -n ivolve get deploy frontend -w
```

The Deployment returns to `2/2` without any action, which shows that the cluster follows the repository.

<img width="1357" height="175" alt="image" src="https://github.com/user-attachments/assets/d421e81c-af10-4af0-9d8d-76907e72c125" />
<img width="2559" height="1399" alt="image" src="https://github.com/user-attachments/assets/e3218ad9-a553-4759-af43-8bb69f3431fd" />

## Validation

| Check | Expected result |
|---|---|
| `kubectl -n argocd get pods` | All ArgoCD pods `Running` |
| `kubectl -n argocd get applications` | `ivolve-app` with `Synced` and `Healthy` |
| Application in the UI | Every resource of `k8s/` in the tree, all `Synced` |
| Image tags | The Deployments run the tags committed by the pipelines |
| Release | A pipeline commit is applied by ArgoCD without any `kubectl apply` |
| Self-heal | `scale --replicas=1` on a Deployment returns to the value in Git |
| Persistence | `mysql-0` and the PVC `data-mysql-0` are untouched by the first sync |
| Application | Sign up and log in work through `http://localhost:8081` |

## Environment Notes

| Area | Floci | AWS |
|---|---|---|
| Ingress health | Traefik runs as `ClusterIP`, so the Ingress never receives an address and ArgoCD keeps it `Progressing` | The cloud load balancer provides the address and the Ingress is `Healthy` |
| Cluster access | kubeconfig of the k3s cluster at `https://localhost:6500`; `aws eks update-kubeconfig` is not reliable after the emulator restarts | `aws eks update-kubeconfig` |
| Images | Loaded into the node, because the node cannot pull from `*.localhost` | Pulled from ECR |

On Floci, a custom health check marks the Ingress as healthy:

```bash
kubectl -n argocd patch configmap argocd-cm --type merge -p '{
  "data": {
    "resource.customizations.health.networking.k8s.io_Ingress": "hs = {}\nhs.status = \"Healthy\"\nreturn hs\n"
  }
}'
kubectl -n argocd rollout restart deploy/argocd-server
kubectl -n argocd rollout restart statefulset/argocd-application-controller
```

This customization is for the emulator only and is not needed on AWS.

## Security Considerations

| Area | Measure |
|---|---|
| Admin password | Changed after the first login; the initial secret is deleted |
| Deployment access | Jenkins has no access to the cluster; only ArgoCD applies changes |
| Source of truth | Every change is a Git commit, so it is reviewable and reversible |
| Repository access | Public repository, read-only access; a private repository needs a token registered in ArgoCD |
| UI exposure | Reached through a local port-forward, not exposed publicly |

## Troubleshooting

| Problem | Cause and fix |
|---|---|
| `You must be logged in to the server (Unauthorized)` | The shell uses a kubeconfig that Floci does not authenticate; use the k3s kubeconfig |
| Application stays `Progressing` | The Ingress has no address on Floci; apply the health customization above |
| `OutOfSync` after a push | Wait for the next poll or use the hard refresh annotation |
| New pod in `ImagePullBackOff` | On Floci the image is not on the node; import it as in Step 5 |
| A deleted resource comes back | Self-heal is working; remove the manifest from Git instead |
| `error forwarding port ... network namespace is closed` | The port-forward targeted a pod being replaced during a rollout; wait for the rollout and retry |

## Cleanup

Remove the Application first. While it exists, self-heal recreates anything that is deleted.

```bash
kubectl delete -f argocd/application.yaml
kubectl delete namespace argocd
```

The Application has no deletion finalizer, so deleting it leaves the resources in `ivolve` running. Remove them afterwards with `kubectl delete -f k8s/`, then continue with the cleanup described in the main README.

## Conclusion

The delivery loop is closed: a commit made by a Jenkins pipeline is picked up by ArgoCD and rolled out to the `ivolve` namespace without any manual deployment, and manual drift on the cluster is reverted automatically. Git is the single source of truth for the state of the application, which makes every release traceable to a commit. Together with the previous steps, the project covers the whole path from source code to a running deployment: containers, infrastructure as code, configuration management, Kubernetes, continuous integration and GitOps continuous deployment.
