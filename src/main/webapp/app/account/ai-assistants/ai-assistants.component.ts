/**
 * Copyright 2017-2024 the original author or authors from the JHipster project.
 *
 * This file is part of the JHipster Online project, see https://github.com/jhipster/jhipster-online
 * for more information.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit } from '@angular/core';

import { AiAssistantAuthorization, AiAssistantsService } from './ai-assistants.service';

/** What each MCP scope lets an assistant do, in the words the consent page uses. */
export const SCOPE_LABELS: { [scope: string]: string } = {
  'jdl:read': 'Read your saved JDL models',
  'jdl:write': 'Create and update your saved JDL models',
  'git:read': 'List the GitHub and GitLab organizations and repositories linked to your account',
  'git:write': 'Push generated code to your GitHub or GitLab repositories, and open pull or merge requests',
  'app:generate': 'Generate applications and CI/CD files with JHipster',
};

@Component({
  selector: 'jhi-ai-assistants',
  templateUrl: './ai-assistants.component.html',
})
export class AiAssistantsComponent implements OnInit {
  authorizations: AiAssistantAuthorization[] = [];
  loading = true;
  error = false;
  confirming: string | null = null;
  revoked: string | null = null;
  revoking: string | null = null;

  constructor(private aiAssistantsService: AiAssistantsService) {}

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loading = true;
    this.error = false;
    this.aiAssistantsService.query().subscribe({
      next: authorizations => {
        this.authorizations = authorizations;
        this.loading = false;
      },
      error: () => {
        this.error = true;
        this.loading = false;
      },
    });
  }

  name(authorization: AiAssistantAuthorization): string {
    return authorization.clientName || authorization.clientId;
  }

  scopeLabel(scope: string): string {
    return SCOPE_LABELS[scope] || scope;
  }

  askRevoke(authorization: AiAssistantAuthorization): void {
    this.confirming = authorization.id;
    this.revoked = null;
  }

  cancelRevoke(): void {
    this.confirming = null;
  }

  revoke(authorization: AiAssistantAuthorization): void {
    // One request at a time: a second click would send a second DELETE, which finds nothing and reports an error
    if (this.revoking) {
      return;
    }
    this.revoking = authorization.id;
    this.aiAssistantsService.revoke(authorization.id).subscribe({
      next: () => this.removed(authorization),
      error: (response: HttpErrorResponse) => {
        this.revoking = null;
        this.confirming = null;
        if (response.status === 404) {
          // Already revoked, from another tab for example: the assistant has no access either way
          this.removed(authorization);
        } else {
          this.error = true;
        }
      },
    });
  }

  private removed(authorization: AiAssistantAuthorization): void {
    this.revoking = null;
    this.confirming = null;
    this.error = false;
    this.revoked = this.name(authorization);
    this.authorizations = this.authorizations.filter(a => a.id !== authorization.id);
  }
}
