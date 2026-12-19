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
import { TestBed } from '@angular/core/testing';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';

import { GitProviderService } from 'app/core/git/git-provider.service';
import { JdlService } from 'app/home/jdl-metadata/jdl.service';
import { CiCdService } from 'app/home/ci-cd/ci-cd.service';

// A GitLab subgroup is a path (parent/child): the website sends it as a query parameter, never as a path segment
describe('Git flows with a GitLab subgroup', () => {
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [HttpClientTestingModule],
    });
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('lists the projects of a subgroup', () => {
    TestBed.inject(GitProviderService).getProjects('gitlab', 'parent/child').subscribe();

    const req = httpMock.expectOne(request => request.url === 'api/gitlab/projects');
    expect(req.request.method).toEqual('GET');
    expect(req.request.params.get('company')).toEqual('parent/child');
  });

  it('applies a JDL to a project of a subgroup', () => {
    TestBed.inject(JdlService).doApplyJdl('gitlab', 'parent/child', 'shop', 'jdl-id').subscribe();

    const req = httpMock.expectOne(request => request.url === 'api/apply-jdl/gitlab/jdl-id');
    expect(req.request.method).toEqual('POST');
    expect(req.request.params.get('organization')).toEqual('parent/child');
    expect(req.request.params.get('project')).toEqual('shop');
  });

  it('configures CI/CD on a project of a subgroup', () => {
    TestBed.inject(CiCdService).addCiCd('gitlab', 'parent/child', 'shop', 'github').subscribe();

    const req = httpMock.expectOne(request => request.url === 'api/ci-cd/gitlab/github');
    expect(req.request.method).toEqual('POST');
    expect(req.request.params.get('organization')).toEqual('parent/child');
    expect(req.request.params.get('project')).toEqual('shop');
  });
});
